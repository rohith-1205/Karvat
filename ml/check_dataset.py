"""Validate and summarize Karvat posture-feature dataset CSV files."""

from __future__ import annotations

import sys
from pathlib import Path
import pandas as pd

FEATURE_COLS_12 = [f"f{i}" for i in range(1, 13)]
APPENDED_FEATURE_COLS = ["f13", "f14", "f15"]
FEATURE_COLS = [*FEATURE_COLS_12, *APPENDED_FEATURE_COLS]

LEGACY_COLUMNS = [
    "session_id",
    "clip_id",
    "subject_id",
    "label",
    "light",
    "cover",
    "placement",
    "timestamp_ms",
    *FEATURE_COLS_12,
    "torso_len",
    "quality",
    "rule_posture",
    "rule_confidence",
    "inference_ms",
    "backend",
    "n_poses",
    "picked_in_roi",
]

COLUMNS_30 = [
    *LEGACY_COLUMNS,
    "side_sign",
    "extra_rotation_deg",
]

EXPECTED_COLUMNS = [
    *COLUMNS_30,
    *APPENDED_FEATURE_COLS,
]

VALID_SIDE_SIGNS = {1, -1}
VALID_ROTATIONS_DEG = {0, 90, 180, 270}

MIN_LABELS_PER_SUBJECT = 3
MIN_ROWS_PER_LABEL = 60


def load_dataset(folder: Path, legacy_side_sign: int | None = None) -> pd.DataFrame:
    """Load and validate every CSV file in `folder`."""
    if not folder.exists() or not folder.is_dir():
        raise SystemExit(f"Dataset folder does not exist or is not a directory: {folder}")

    csv_files = sorted(
        path for path in folder.glob("*.csv") if path.name != "dataset_summary.csv"
    )
    if not csv_files:
        raise SystemExit(f"No CSV files found in {folder}")

    frames: list[pd.DataFrame] = []
    for csv_path in csv_files:
        df = pd.read_csv(csv_path, keep_default_na=True)
        cols = list(df.columns)
        if cols == EXPECTED_COLUMNS or cols == COLUMNS_30:
            side_vals = pd.to_numeric(df["side_sign"], errors="coerce")
            rot_vals = pd.to_numeric(df["extra_rotation_deg"], errors="coerce")
            if side_vals.isna().any() or not set(side_vals.astype(int).unique()).issubset(VALID_SIDE_SIGNS):
                raise ValueError(f"Invalid side_sign values in {csv_path.name}; expected only +1 or -1.")
            if rot_vals.isna().any() or not set(rot_vals.astype(int).unique()).issubset(VALID_ROTATIONS_DEG):
                raise ValueError(f"Invalid extra_rotation_deg values in {csv_path.name}; expected 0/90/180/270.")
            df["side_sign"] = side_vals.astype(int)
            df["extra_rotation_deg"] = rot_vals.astype(int)
            df["camera_setup_legacy"] = False
            if cols == COLUMNS_30:
                for appended_col in APPENDED_FEATURE_COLS:
                    df[appended_col] = pd.NA
        elif cols == LEGACY_COLUMNS:
            if legacy_side_sign is None:
                raise ValueError(
                    f"Header mismatch in {csv_path.name}: missing side_sign and extra_rotation_deg columns.\n"
                    f"  Expected: {EXPECTED_COLUMNS}\n"
                    f"  Found:    {cols}\n"
                    "  If loading an older 28-column CSV, pass --trained-side-sign explicitly."
                )
            print(
                f"WARNING: {csv_path.name} uses legacy 28-column header without camera setup columns; "
                f"applying explicit --trained-side-sign={legacy_side_sign}."
            )
            df["side_sign"] = int(legacy_side_sign)
            df["extra_rotation_deg"] = pd.NA
            df["camera_setup_legacy"] = True
            for appended_col in APPENDED_FEATURE_COLS:
                df[appended_col] = pd.NA
        else:
            raise ValueError(
                f"Header mismatch in {csv_path.name}.\n"
                f"  Expected: {EXPECTED_COLUMNS}\n"
                f"  Found:    {cols}"
            )
        df["source_file"] = csv_path.name
        frames.append(df)

    combined = pd.concat(frames, ignore_index=True)
    print(f"Loaded {len(combined)} rows from {len(csv_files)} CSV file(s) in {folder}")
    return combined


def build_summary(df: pd.DataFrame) -> pd.DataFrame:
    """Aggregate row counts and quality stats by subject x label x light x cover."""
    work = df.copy()
    work["missing_features"] = work[FEATURE_COLS_12].isna().any(axis=1)
    work["quality_not_ok"] = work["quality"] != "OK"

    summary = (
        work.groupby(["subject_id", "label", "light", "cover"], dropna=False)
        .agg(
            rows=("timestamp_ms", "count"),
            clips=("clip_id", "nunique"),
            missing_features_pct=("missing_features", lambda s: round(100.0 * s.mean(), 1)),
            quality_not_ok_pct=("quality_not_ok", lambda s: round(100.0 * s.mean(), 1)),
        )
        .reset_index()
        .sort_values(["subject_id", "label", "light", "cover"])
    )
    return summary


def print_report(df: pd.DataFrame, summary: pd.DataFrame) -> None:
    """Print coverage tables, missing-feature rates, quality rates, and warnings."""
    print("\n=== Rows per subject x label x light x cover ===")
    print(summary.to_string(index=False))

    missing_pct = 100.0 * df[FEATURE_COLS_12].isna().any(axis=1).mean()
    print(f"\nOverall rows with missing features: {missing_pct:.1f}%")

    print("\n=== Quality != OK percentage by cover type ===")
    cover_stats = (
        df.assign(quality_not_ok=df["quality"] != "OK")
        .groupby("cover", dropna=False)
        .agg(
            rows=("timestamp_ms", "count"),
            quality_not_ok_pct=("quality_not_ok", lambda s: round(100.0 * s.mean(), 1)),
        )
        .reset_index()
    )
    print(cover_stats.to_string(index=False))

    print("\n=== Camera setup per session ===")
    session_setup = (
        df.groupby(["session_id", "source_file"], dropna=False)
        .agg(
            rows=("timestamp_ms", "count"),
            side_sign=("side_sign", lambda s: ",".join(str(int(v)) for v in sorted(s.dropna().unique())) or "n/a"),
            extra_rotation_deg=(
                "extra_rotation_deg",
                lambda s: ",".join(str(int(v)) for v in sorted(s.dropna().unique())) or "n/a",
            ),
        )
        .reset_index()
        .sort_values(["session_id", "source_file"])
    )
    print(session_setup.to_string(index=False))

    print("\n=== Coverage warnings ===")
    warnings: list[str] = []
    unique_signs = sorted(int(v) for v in df["side_sign"].dropna().unique())
    if len(unique_signs) > 1:
        warnings.append(
            f"Sessions mix different side_sign values: {unique_signs}. "
            "Training will fail unless split by camera mounting side."
        )
    unique_rots = sorted(int(v) for v in df["extra_rotation_deg"].dropna().unique())
    if len(unique_rots) > 1:
        warnings.append(
            f"Sessions mix different extra_rotation_deg values: {unique_rots}."
        )
    for subject_id, subj_df in df.groupby("subject_id"):
        label_counts = subj_df["label"].value_counts()
        if len(label_counts) < MIN_LABELS_PER_SUBJECT:
            warnings.append(
                f"Subject {subject_id} has only {len(label_counts)} label(s) "
                f"(expected >= {MIN_LABELS_PER_SUBJECT})."
            )
        for label, count in label_counts.items():
            if count < MIN_ROWS_PER_LABEL:
                warnings.append(
                    f"Subject {subject_id} label {label} has {count} rows "
                    f"(expected >= {MIN_ROWS_PER_LABEL})."
                )

    if warnings:
        for warning in warnings:
            print(f"WARNING: {warning}")
    else:
        print("None - all subjects meet minimum label and row counts.")


def main() -> None:
    if len(sys.argv) != 2:
        raise SystemExit("Usage: python ml/check_dataset.py <dataset_folder>")

    dataset_folder = Path(sys.argv[1]).expanduser().resolve()
    df = load_dataset(dataset_folder)
    summary = build_summary(df)
    print_report(df, summary)

    out_dir = Path(__file__).resolve().parent / "out"
    out_dir.mkdir(parents=True, exist_ok=True)
    out_csv = out_dir / "dataset_summary.csv"
    summary.to_csv(out_csv, index=False)
    print(f"\nSaved summary CSV to {out_csv}")


if __name__ == "__main__":
    main()
