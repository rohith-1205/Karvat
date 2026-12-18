"""Analyze Karvat validation trials + perf CSVs and emit docs/results/validation.md."""

from __future__ import annotations

import argparse
import csv
from datetime import date
from pathlib import Path
from statistics import mean
from typing import Any


THERMAL_ORDER = {
    "n/a": -1,
    "NONE": 0,
    "LIGHT": 1,
    "MODERATE": 2,
    "SEVERE": 3,
    "CRITICAL": 4,
    "EMERGENCY": 5,
    "SHUTDOWN": 6,
}


def read_csv_files(paths: list[Path]) -> list[dict[str, str]]:
    rows: list[dict[str, str]] = []
    for path in paths:
        if not path.is_file():
            continue
        with path.open("r", encoding="utf-8", newline="") as handle:
            reader = csv.DictReader(handle)
            for row in reader:
                rows.append({k: (v or "").strip() for k, v in row.items() if k is not None})
    return rows


def collect_files(explicit: list[Path], directory: Path | None, pattern: str) -> list[Path]:
    found: list[Path] = list(explicit)
    if directory is not None and directory.is_dir():
        found.extend(sorted(directory.glob(pattern)))
    # Deduplicate preserving order
    seen: set[Path] = set()
    unique: list[Path] = []
    for p in found:
        rp = p.resolve()
        if rp not in seen:
            seen.add(rp)
            unique.append(rp)
    return unique


def summarize_v3(trial_rows: list[dict[str, str]]) -> str:
    v3_rows = [r for r in trial_rows if r.get("trial_type") == "V3"]
    if not v3_rows:
        return "Not run yet"
    detected_latencies: list[float] = []
    for row in v3_rows:
        notes = row.get("notes", "")
        lat_raw = row.get("latency_ms", "")
        if "missed" not in notes.lower() and lat_raw:
            try:
                detected_latencies.append(float(lat_raw))
            except ValueError:
                pass
    total = len(v3_rows)
    detected_count = len(detected_latencies)
    if detected_latencies:
        mean_ms = mean(detected_latencies)
        max_ms = max(detected_latencies)
        return (
            f"{detected_count}/{total} detected; "
            f"mean latency `{mean_ms:.0f} ms` ({mean_ms / 1000.0:.1f} s), "
            f"max latency `{max_ms:.0f} ms` ({max_ms / 1000.0:.1f} s)"
        )
    return f"{detected_count}/{total} detected; no detected latencies recorded"


def summarize_v4(trial_rows: list[dict[str, str]]) -> str:
    v4_rows = [r for r in trial_rows if r.get("trial_type") == "V4"]
    if not v4_rows:
        return "Not run yet"
    sessions: dict[str, int] = {}
    for row in v4_rows:
        tno = row.get("trial_no") or "1"
        notes = row.get("notes", "")
        if notes.startswith("false_prompt"):
            sessions[tno] = sessions.get(tno, 0) + 1
        elif tno not in sessions:
            sessions[tno] = 0
    total_sessions = len(sessions)
    total_prompts = sum(sessions.values())
    per_session = total_prompts / max(total_sessions, 1)
    return f"{total_prompts} false prompts across {total_sessions} still session(s) ({per_session:.2f} prompts/session)"


def summarize_v5(trial_rows: list[dict[str, str]]) -> str:
    v5_rows = [r for r in trial_rows if r.get("trial_type") == "V5"]
    if not v5_rows:
        return "Not run yet"
    total = len(v5_rows)
    view_lost_count = sum(1 for r in v5_rows if r.get("view_lost_fired", "").lower() == "true")
    clock_reset_count = sum(1 for r in v5_rows if r.get("clock_reset", "").lower() == "true")
    latencies = []
    for r in v5_rows:
        if r.get("view_lost_fired", "").lower() == "true" and r.get("latency_ms"):
            try:
                latencies.append(float(r["latency_ms"]))
            except ValueError:
                pass
    lat_str = f", mean VIEW_LOST latency `{mean(latencies):.0f} ms`" if latencies else ""
    status = "PASS (0 clock resets)" if clock_reset_count == 0 else f"FAIL ({clock_reset_count} clock resets!)"
    return f"{view_lost_count}/{total} `VIEW_LOST` fired{lat_str}; clock resets: `{clock_reset_count}` — {status}"


def summarize_v7(perf_rows: list[dict[str, str]]) -> str:
    if not perf_rows:
        return "Not run yet"
    by_backend: dict[str, list[tuple[int, int]]] = {}
    for r in perf_rows:
        backend = r.get("backend", "")
        if not backend:
            continue
        try:
            p50 = int(float(r["p50_ms"]))
            p95 = int(float(r["p95_ms"]))
        except (KeyError, ValueError):
            continue
        by_backend.setdefault(backend, []).append((p50, p95))

    if not by_backend:
        return "Not run yet"

    parts: list[str] = []
    for backend in ("CPU", "GPU"):
        entries = by_backend.get(backend)
        if entries:
            p50_vals = sorted(e[0] for e in entries)
            p95_vals = sorted(e[1] for e in entries)
            parts.append(
                f"{backend}: p50 `{p50_vals[len(p50_vals) // 2]} ms`, "
                f"p95 `{p95_vals[len(p95_vals) // 2]} ms` ({len(entries)} samples)"
            )
        else:
            parts.append(f"{backend}: Not run yet")
    return " · ".join(parts)


def summarize_v8(perf_rows: list[dict[str, str]], trial_rows: list[dict[str, str]]) -> dict[str, str]:
    v8_trials = [r for r in trial_rows if r.get("trial_type") == "V8"]
    if not perf_rows and not v8_trials:
        return {
            "drain": "Not run yet",
            "battery_temp": "Not run yet",
            "max_thermal": "Not run yet",
        }

    if not perf_rows:
        return {
            "drain": v8_trials[-1].get("notes") or "Not run yet",
            "battery_temp": "See trials notes (no perf CSV rows)",
            "max_thermal": "See trials notes (no perf CSV rows)",
        }

    parsed: list[dict[str, Any]] = []
    for r in perf_rows:
        try:
            t_ms = int(float(r["t"]))
            pct = int(float(r["battery_pct"]))
            charging = r.get("is_charging", "").lower() == "true"
            temp_c = float(r["battery_temp_c"])
            thermal = r.get("thermal_status", "n/a") or "n/a"
        except (KeyError, ValueError):
            continue
        parsed.append({
            "t": t_ms,
            "pct": pct,
            "charging": charging,
            "temp_c": temp_c,
            "thermal": thermal,
        })

    if not parsed:
        return {
            "drain": "Not run yet",
            "battery_temp": "Not run yet",
            "max_thermal": "Not run yet",
        }

    parsed.sort(key=lambda x: x["t"])
    any_charging = any(p["charging"] for p in parsed)
    if any_charging:
        drain_str = "Not valid — phone was charging"
    elif len(parsed) < 2 or (parsed[-1]["t"] - parsed[0]["t"]) < 60_000:
        drain_str = "Not run yet (need >= 2 non-charging samples spanning >= 1 min)"
    else:
        hours = (parsed[-1]["t"] - parsed[0]["t"]) / 3_600_000.0
        drop = parsed[0]["pct"] - parsed[-1]["pct"]
        drain_str = f"{drop / hours:.1f} pp/h ({parsed[0]['pct']}% -> {parsed[-1]['pct']}% over {hours:.2f} h)"

    start_temp = parsed[0]["temp_c"]
    end_temp = parsed[-1]["temp_c"]
    max_temp = max(p["temp_c"] for p in parsed)
    temp_str = f"start `{start_temp:.1f} °C`, end `{end_temp:.1f} °C`, max `{max_temp:.1f} °C`"

    max_thermal = max(parsed, key=lambda p: THERMAL_ORDER.get(p["thermal"], -1))["thermal"]
    return {
        "drain": drain_str,
        "battery_temp": temp_str,
        "max_thermal": max_thermal,
    }


def generate_validation_markdown(
    trial_rows: list[dict[str, str]],
    perf_rows: list[dict[str, str]],
    phone_model: str,
    run_date: str,
) -> str:
    v3_text = summarize_v3(trial_rows)
    v4_text = summarize_v4(trial_rows)
    v5_text = summarize_v5(trial_rows)
    v7_text = summarize_v7(perf_rows)
    v8 = summarize_v8(perf_rows, trial_rows)

    lines = [
        "# Karvat Field Validation Summary",
        "",
        f"- **Phone model:** {phone_model}",
        f"- **Date:** {run_date}",
        f"- **Trials rows loaded:** {len(trial_rows)}",
        f"- **Performance rows loaded:** {len(perf_rows)}",
        "",
        "| Check | Result |",
        "| --- | --- |",
        f"| **V3 — Turn detection** | {v3_text} |",
        f"| **V4 — False prompts (still session)** | {v4_text} |",
        f"| **V5 — Occlusion fail-safe** | {v5_text} |",
        f"| **V7 — Inference speed (CPU vs GPU)** | {v7_text} |",
        f"| **V8 — Battery drain (not charging)** | {v8['drain']} |",
        f"| **V8 — Battery temperature** | {v8['battery_temp']} |",
        f"| **V8 — Max device thermal status** | {v8['max_thermal']} |",
        "",
    ]
    return "\n".join(lines)


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Analyze Karvat trials + perf CSVs into validation.md.")
    parser.add_argument("--trials-csv", type=Path, nargs="*", default=[])
    parser.add_argument("--trials-dir", type=Path, default=None)
    parser.add_argument("--perf-csv", type=Path, nargs="*", default=[])
    parser.add_argument("--perf-dir", type=Path, default=None)
    parser.add_argument("--phone-model", type=str, default="Not specified (pass --phone-model)")
    parser.add_argument("--date", type=str, default=date.today().isoformat())
    parser.add_argument("--out", type=Path, default=Path("docs/results/validation.md"))
    return parser.parse_args()


def main() -> None:
    args = parse_args()
    trial_files = collect_files(args.trials_csv, args.trials_dir, "*.csv")
    perf_files = collect_files(args.perf_csv, args.perf_dir, "*.csv")

    trial_rows = read_csv_files(trial_files)
    perf_rows = read_csv_files(perf_files)

    markdown = generate_validation_markdown(
        trial_rows=trial_rows,
        perf_rows=perf_rows,
        phone_model=args.phone_model,
        run_date=args.date,
    )
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(markdown, encoding="utf-8")
    print(f"Wrote validation summary to {args.out}")


if __name__ == "__main__":
    main()
