# SYNTHETIC TEST REPORT (NOT REAL DATA) — Posture Model Evaluation

> **Evaluation method:** Subject-held-out Leave-One-Subject-Out (LOSO) cross-validation across 4 subjects (2493 `SUPINE`/`LEFT`/`RIGHT` frames, `trained_side_sign = 1`).
> **Fair comparison used (`ModelPolicy`):** 3-class (`SUPINE` vs `LEFT_SIDE` vs `RIGHT_SIDE`) — Both RuleClassifier v0 and LR v1 reported left/right reliably (`report_left_right = true`). `lr_macro_f1 = 1.000` vs `rules_macro_f1 = 0.985`.
> **Hyperparameter note:** Regularization `C` was selected from `{0.1, 1.0, 10.0}` using mean LOSO macro-F1 **on the same folds** (metrics may be slightly optimistic).

## Dataset Accounting (Kept vs Excluded Rows)

| Category | Rows | Notes |
| --- | --- | --- |
| Total CSV rows loaded | 3600 | All subjects & conditions |
| Kept for training/eval: `quality=OK` | 2419 | Features present |
| Kept for training/eval: `quality=LOW_CONFIDENCE` | 74 | Kept with features; Rules v0 baseline counts these as `UNCLEAR` (wrong) |
| **Total kept for LOSO training/eval** | **2493** | `OK` + `LOW_CONFIDENCE` |
| Excluded main-label (`NO_PERSON`) | 0 | No person picked in bed ROI |
| Excluded main-label (`LOW_VISIBILITY`) | 387 | Core visibility below threshold |
| Excluded main-label (`TOO_SMALL`) | 0 | Torso too small |
| Excluded main-label (missing features) | 0 | Incomplete feature vector |
| Excluded aside labels (for gate checks only) | 720 | `EMPTY_BED`: 240, `TRANSITION`: 240, `UNCLEAR_SET`: 240 |

## Hyperparameter Selection (`C`)

| C | LOSO 3-Class Macro-F1 |
| --- | --- |
| 0.1 | 1.000 |
| 1.0 | 1.000 |
| 10.0 | 1.000 |

Chosen `C = 0.1` (selected on the same LOSO folds).

## Subject-Held-Out Comparison: LR v1 vs RuleClassifier v0

Fair comparison exported to `ModelPolicy`: **3-class (`SUPINE` vs `LEFT_SIDE` vs `RIGHT_SIDE`)** (`3class`).

| Metric | LR v1 (LOSO) | RuleClassifier v0 |
| --- | --- | --- |
| Frame-level 2-Class (`SUPINE` vs `SIDE`) Accuracy | 1.000 | 0.970 |
| Frame-level 2-Class (`SUPINE` vs `SIDE`) Macro-F1 | 1.000 | 0.983 |
| Frame-level 3-Class Accuracy | 1.000 | 0.970 |
| Frame-level 3-Class Macro-F1 | 1.000 | 0.985 |
| Clip-level Majority-Vote 2-Class Accuracy | 1.000 | 1.000 |
| Clip-level Majority-Vote 2-Class Macro-F1 | 1.000 | 1.000 |
| Clip-level Majority-Vote 3-Class Accuracy | 1.000 | 1.000 |
| Clip-level Majority-Vote 3-Class Macro-F1 | 1.000 | 1.000 |
| `LEFT_SIDE` vs `RIGHT_SIDE` Balanced Acc (LR side guess) | 1.000 | 0.977 |

**LR side-guess quality (caregiver suggestion, always reported):** balanced accuracy `1.000` (`report_left_right = true`, gate threshold `0.85`).
**Preferred model (`3class` fair macro-F1):** `lr_v1`.

### Per-Class Precision & Recall (LR v1, LOSO)

| Class | Precision | Recall | F1 | Support |
| --- | --- | --- | --- | --- |
| SUPINE | 1.000 | 1.000 | 1.000 | 866 |
| LEFT_SIDE | 1.000 | 1.000 | 1.000 | 810 |
| RIGHT_SIDE | 1.000 | 1.000 | 1.000 | 817 |

![LOSO Confusion Matrix](confusion_matrix.png)

### Accuracy by Lighting and Cover (3class)

| Condition | Rows | LR v1 Acc (3class) | RuleClassifier v0 Acc (3class) |
| --- | --- | --- | --- |
| light=NORMAL | 1773 | 1.000 | 0.976 |
| light=DIM | 720 | 1.000 | 0.956 |
| cover=NONE | 1440 | 1.000 | 0.965 |
| cover=SHEET | 720 | 1.000 | 0.978 |

## Quality Gate Evaluation (Aside Rows)

| Check | Rows | Rate (%) |
| --- | --- | --- |
| `BLANKET` marked `UNCLEAR` | 720 | 54.7% |
| `UNCLEAR_SET` marked `UNCLEAR` | 240 | 99.2% |
| Clean `NONE`/`SHEET` wrongly gated (false-unclear) | 2160 | 3.1% |
| `EMPTY_BED` marked `NO_PERSON` | 240 | 100.0% |

## Threshold Tuning (LOSO)

### `MIN_CONFIDENCE` Sweep

| Threshold | Coverage (%) | Accepted Accuracy (%) |
| --- | --- | --- |
| 0.50 | 100.0% | 100.0% |
| 0.55 | 100.0% | 100.0% |
| 0.60 | 100.0% | 100.0% |
| 0.65 | 100.0% | 100.0% |
| 0.70 | 100.0% | 100.0% |
| 0.75 | 100.0% | 100.0% |
| 0.80 | 100.0% | 100.0% |
| 0.85 | 100.0% | 100.0% |
| 0.90 | 100.0% | 100.0% |
| 0.95 | 100.0% | 100.0% |

Recommended `MIN_CONFIDENCE = 0.50`.

![Confidence Sweep](confidence_sweep.png)

### `SUPINE_SHOULDER_WIDTH` Sweep (RuleClassifier v0, 2-class)

| Threshold (`f1`) | 2-Class Acc | 2-Class Macro-F1 |
| --- | --- | --- |
| 0.30 | 0.734 | 0.733 |
| 0.35 | 0.906 | 0.901 |
| 0.40 | 0.979 | 0.977 |
| 0.45 | 0.996 | 0.995 |
| 0.50 | 1.000 | 1.000 |
| 0.55 | 0.996 | 0.996 |
| 0.60 | 0.976 | 0.973 |
| 0.65 | 0.936 | 0.926 |
| 0.70 | 0.864 | 0.832 |
| 0.75 | 0.769 | 0.676 |

Best `SUPINE_SHOULDER_WIDTH = 0.50` (macro-F1 `1.000`).

### `MIN_CORE_VIS` Sweep (`f10`)

| Threshold (`f10`) | `BLANKET` Caught (%) | Clean False-Unclear (%) |
| --- | --- | --- |
| 0.30 | 0.8% | 0.0% |
| 0.35 | 4.6% | 0.0% |
| 0.40 | 14.7% | 0.0% |
| 0.45 | 30.7% | 0.0% |
| 0.50 | 53.8% | 0.0% |
| 0.55 | 76.4% | 0.0% |
| 0.60 | 92.5% | 0.7% |
| 0.65 | 98.1% | 2.5% |
| 0.70 | 99.7% | 8.6% |
| 0.75 | 100.0% | 22.5% |
| 0.80 | 100.0% | 42.5% |

Recommended `MIN_CORE_VIS = 0.65`.

## Limitations & Failures Observed

- **Synthetic vs real check:** This report was generated on **SYNTHETIC** fixture data strictly to verify the pipeline code; do not cite these numbers for clinical or product claims.
- **Blanket occlusion:** Heavy blankets reduce core landmark visibility and degrade shoulder-width cues, triggering `UNCLEAR` rather than risking a false turn.
- **Transition frames:** Frames captured mid-turn (`TRANSITION`) are excluded from static posture training and handled via temporal debouncing at runtime.
