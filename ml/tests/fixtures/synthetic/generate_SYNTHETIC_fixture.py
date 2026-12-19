"""Generate a SYNTHETIC — for testing the code only fixture CSV in ml/tests/fixtures/synthetic/."""

from __future__ import annotations

import csv
from pathlib import Path
import numpy as np

OUT_PATH = Path(__file__).resolve().parent / "karvat_SYNTHETIC_for_testing_only.csv"

HEADER = [
    "session_id",
    "clip_id",
    "subject_id",
    "label",
    "light",
    "cover",
    "placement",
    "timestamp_ms",
    *[f"f{i}" for i in range(1, 13)],
    "torso_len",
    "quality",
    "rule_posture",
    "rule_confidence",
    "inference_ms",
    "backend",
    "n_poses",
    "picked_in_roi",
    "side_sign",
    "extra_rotation_deg",
]


def rule_eval(f1: float, f3: float, f10: float, torso_len: float) -> tuple[str, str, float]:
    """Mirror RuleClassifier v0 + QualityGate on synthetic features."""
    if f10 < 0.5:
        return "LOW_VISIBILITY", "UNCLEAR", 0.0
    if torso_len < 0.08:
        return "TOO_SMALL", "UNCLEAR", 0.0

    conf = float(np.clip(0.5 + abs(f1 - 0.50) / 0.40, 0.5, 1.0))
    if f1 >= 0.50:
        posture = "SUPINE"
    else:
        posture = "LEFT_SIDE" if f3 >= 0.0 else "RIGHT_SIDE"
        nose_factor = float(np.clip(abs(f3) / 0.15, 0.0, 1.0))
        conf = 0.5 + (conf - 0.5) * nose_factor

    if conf < 0.70:
        return "LOW_CONFIDENCE", "UNCLEAR", round(conf, 4)
    return "OK", posture, round(conf, 4)


def make_features(
    rng: np.random.Generator,
    label: str,
    light: str,
    cover: str,
    subj_offset: float,
) -> tuple[list[float], float]:
    """Sample realistic body-frame features f1..f12 and torso_len for synthetic testing."""
    vis_shift = -0.06 if light == "DIM" else 0.0
    if cover == "SHEET":
        vis_shift -= 0.05
    elif cover == "BLANKET":
        vis_shift -= 0.36

    if label == "SUPINE":
        f1 = rng.normal(0.72 + subj_offset, 0.07)
        f2 = rng.normal(0.42, 0.05)
        f3 = rng.normal(0.0, 0.04)
        f4 = rng.normal(0.0, 0.05)
        f5 = rng.normal(0.0, 0.04)
        f6 = rng.normal(0.0, 0.05)
        f7 = rng.normal(0.0, 0.05)
        f8 = rng.normal(0.70, 0.08)
        f9 = rng.normal(0.40, 0.06)
        f10 = float(np.clip(rng.normal(0.88 + vis_shift, 0.07), 0.10, 0.99))
        f11 = float(np.clip(rng.normal(0.90 + vis_shift * 0.4, 0.06), 0.15, 0.99))
        f12 = rng.normal(88.0, 5.0)
    elif label == "LEFT":
        f1 = rng.normal(0.28 + subj_offset * 0.5, 0.06)
        f2 = rng.normal(0.24, 0.05)
        f3 = rng.normal(0.21, 0.05)
        f4 = rng.normal(0.28, 0.08)
        f5 = rng.normal(0.20, 0.06)
        f6 = rng.normal(0.16, 0.06)
        f7 = rng.normal(0.12, 0.05)
        f8 = rng.normal(0.14, 0.06)
        f9 = rng.normal(0.11, 0.05)
        f10 = float(np.clip(rng.normal(0.83 + vis_shift, 0.08), 0.10, 0.99))
        f11 = float(np.clip(rng.normal(0.82 + vis_shift * 0.4, 0.08), 0.15, 0.99))
        f12 = rng.normal(90.0, 6.0)
    elif label == "RIGHT":
        f1 = rng.normal(0.29 + subj_offset * 0.5, 0.06)
        f2 = rng.normal(0.24, 0.05)
        f3 = rng.normal(-0.20, 0.05)
        f4 = rng.normal(-0.27, 0.08)
        f5 = rng.normal(-0.19, 0.06)
        f6 = rng.normal(-0.15, 0.06)
        f7 = rng.normal(-0.11, 0.05)
        f8 = rng.normal(-0.13, 0.06)
        f9 = rng.normal(-0.10, 0.05)
        f10 = float(np.clip(rng.normal(0.84 + vis_shift, 0.08), 0.10, 0.99))
        f11 = float(np.clip(rng.normal(0.82 + vis_shift * 0.4, 0.08), 0.15, 0.99))
        f12 = rng.normal(-89.0, 6.0)
    elif label == "UNCLEAR_SET":
        f1 = rng.normal(0.45, 0.14)
        f2 = rng.normal(0.30, 0.10)
        f3 = rng.normal(0.02, 0.12)
        f4 = rng.normal(0.0, 0.15)
        f5 = rng.normal(0.0, 0.12)
        f6 = rng.normal(0.0, 0.12)
        f7 = rng.normal(0.0, 0.12)
        f8 = rng.normal(0.20, 0.25)
        f9 = rng.normal(0.15, 0.20)
        f10 = float(np.clip(rng.normal(0.32, 0.10), 0.05, 0.65))
        f11 = float(np.clip(rng.normal(0.28, 0.10), 0.05, 0.65))
        f12 = rng.normal(75.0, 18.0)
    else:  # TRANSITION
        f1 = rng.normal(0.48, 0.11)
        f2 = rng.normal(0.31, 0.07)
        f3 = rng.normal(0.05, 0.10)
        f4 = rng.normal(0.04, 0.10)
        f5 = rng.normal(0.03, 0.08)
        f6 = rng.normal(0.03, 0.08)
        f7 = rng.normal(0.02, 0.08)
        f8 = rng.normal(0.30, 0.20)
        f9 = rng.normal(0.20, 0.15)
        f10 = float(np.clip(rng.normal(0.80 + vis_shift, 0.08), 0.10, 0.99))
        f11 = float(np.clip(rng.normal(0.78, 0.09), 0.10, 0.99))
        f12 = rng.normal(86.0, 10.0)

    torso_len = float(np.clip(rng.normal(0.36, 0.04), 0.18, 0.55))
    feats = [round(float(v), 5) for v in (f1, f2, f3, f4, f5, f6, f7, f8, f9, f10, f11, f12)]
    return feats, round(torso_len, 5)


def main() -> None:
    rng = np.random.default_rng(seed=42)
    subjects = ["S01", "S02", "S03", "S04"]
    rows = []
    ts = 1797565000000
    clip_num = 0

    for s_idx, subject in enumerate(subjects):
        subj_offset = (s_idx - 1.5) * 0.03

        # 3 positions x 4 lighting/cover conditions (60 rows per clip = 30s at 500ms)
        for pos in ["SUPINE", "LEFT", "RIGHT"]:
            for light, cover in [
                ("NORMAL", "NONE"),
                ("DIM", "NONE"),
                ("NORMAL", "SHEET"),
                ("NORMAL", "BLANKET"),
            ]:
                clip_num += 1
                clip_id = f"C{clip_num:03d}"
                for _ in range(60):
                    ts += 500
                    feats, torso_len = make_features(rng, pos, light, cover, subj_offset)
                    quality, r_post, r_conf = rule_eval(feats[0], feats[2], feats[9], torso_len)
                    rows.append([
                        "SYNTHETIC_TEST_ONLY",
                        clip_id,
                        subject,
                        pos,
                        light,
                        cover,
                        "SYNTHETIC - for testing the code only",
                        ts,
                        *feats,
                        torso_len,
                        quality,
                        r_post,
                        r_conf,
                        int(rng.integers(14, 24)),
                        "CPU",
                        1,
                        1,
                        1,
                        0,
                    ])

        # UNCLEAR_SET (60 rows)
        clip_num += 1
        for _ in range(60):
            ts += 500
            feats, torso_len = make_features(rng, "UNCLEAR_SET", "NORMAL", "BLANKET", subj_offset)
            quality, r_post, r_conf = rule_eval(feats[0], feats[2], feats[9], torso_len)
            rows.append([
                "SYNTHETIC_TEST_ONLY",
                f"C{clip_num:03d}",
                subject,
                "UNCLEAR_SET",
                "NORMAL",
                "BLANKET",
                "SYNTHETIC - for testing the code only",
                ts,
                *feats,
                torso_len,
                quality,
                r_post,
                r_conf,
                int(rng.integers(14, 24)),
                "CPU",
                1,
                1,
                1,
                0,
            ])

        # EMPTY_BED (60 rows, no person picked)
        clip_num += 1
        for _ in range(60):
            ts += 500
            rows.append([
                "SYNTHETIC_TEST_ONLY",
                f"C{clip_num:03d}",
                subject,
                "EMPTY_BED",
                "NORMAL",
                "NONE",
                "SYNTHETIC - for testing the code only",
                ts,
                *[""] * 13,
                "NO_PERSON",
                "NO_PERSON",
                0.0,
                int(rng.integers(10, 18)),
                "CPU",
                0,
                0,
                1,
                0,
            ])

        # TRANSITION (60 rows)
        clip_num += 1
        for _ in range(60):
            ts += 500
            feats, torso_len = make_features(rng, "TRANSITION", "NORMAL", "NONE", subj_offset)
            quality, r_post, r_conf = rule_eval(feats[0], feats[2], feats[9], torso_len)
            rows.append([
                "SYNTHETIC_TEST_ONLY",
                f"C{clip_num:03d}",
                subject,
                "TRANSITION",
                "NORMAL",
                "NONE",
                "SYNTHETIC - for testing the code only",
                ts,
                *feats,
                torso_len,
                quality,
                r_post,
                r_conf,
                int(rng.integers(14, 24)),
                "CPU",
                1,
                1,
                1,
                0,
            ])

    with OUT_PATH.open("w", newline="", encoding="utf-8") as f:
        writer = csv.writer(f)
        writer.writerow(HEADER)
        writer.writerows(rows)

    print(f"Generated {len(rows)} SYNTHETIC rows in {OUT_PATH}")


if __name__ == "__main__":
    main()
