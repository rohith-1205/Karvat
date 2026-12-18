# SYNTHETIC TEST REPORT (NOT REAL DATA) — Posture Model Evaluation

> **Evaluation method:** Subject-held-out Leave-One-Subject-Out (LOSO) cross-validation across 4 subjects (2419 clean `SUPINE`/`LEFT`/`RIGHT` frames).
> **Hyperparameter note:** Regularization `C` was selected from `{0.1, 1.0, 10.0}` using mean LOSO macro-F1 on the same folds (slightly optimistic).

## Hyperparameter Selection (`C`)

| C | LOSO Macro-F1 |
| --- | --- |
| 0.1 | 1.000 |
| 1.0 | 1.000 |
| 10.0 | 1.000 |

Chosen `C = 0.1`.

## Subject-Held-Out Comparison: LR v1 vs RuleClassifier v0

| Metric | LR v1 (LOSO) | RuleClassifier v0 |
| --- | --- | --- |
| Frame-level Accuracy | 1.000 | 1.000 |
| Frame-level Macro-F1 | 1.000 | 1.000 |
| Clip-level Majority-Vote Accuracy | 1.000 | 1.000 |
| Clip-level Majority-Vote Macro-F1 | 1.000 | 1.000 |
| 2-Class (`SUPINE` vs `SIDE`) Macro-F1 | 1.000 | 1.000 |
| `LEFT_SIDE` vs `RIGHT_SIDE` Balanced Acc | 1.000 | 1.000 |

**Left/Right reliability decision:** `reportLeftRight = true` (LR balanced accuracy `1.000`, threshold `0.85`).
**Preferred model:** `lr_v1`.

### Per-Class Precision & Recall (LR v1, LOSO)

| Class | Precision | Recall | F1 | Support |
| --- | --- | --- | --- | --- |
| SUPINE | 1.000 | 1.000 | 1.000 | 830 |
| LEFT_SIDE | 1.000 | 1.000 | 1.000 | 794 |
| RIGHT_SIDE | 1.000 | 1.000 | 1.000 | 795 |

![LOSO Confusion Matrix](confusion_matrix.png)

### Accuracy by Lighting and Cover

| Condition | Rows | LR v1 Acc | RuleClassifier v0 Acc |
| --- | --- | --- | --- |
| light=NORMAL | 1731 | 1.000 | 1.000 |
| light=DIM | 688 | 1.000 | 1.000 |
| cover=NONE | 1389 | 1.000 | 1.000 |
| cover=SHEET | 704 | 1.000 | 1.000 |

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
| 0.30 | 0.741 | 0.740 |
| 0.35 | 0.918 | 0.913 |
| 0.40 | 0.991 | 0.990 |
| 0.45 | 1.000 | 1.000 |
| 0.50 | 1.000 | 1.000 |
| 0.55 | 1.000 | 1.000 |
| 0.60 | 0.990 | 0.989 |
| 0.65 | 0.949 | 0.941 |
| 0.70 | 0.875 | 0.845 |
| 0.75 | 0.777 | 0.687 |

Best `SUPINE_SHOULDER_WIDTH = 0.45` (macro-F1 `1.000`).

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
