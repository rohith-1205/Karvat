# Karvat Dataset Collection & Verification

Private, numbers-only dataset workflow for posture classifier tuning and evaluation. **No camera images, video, or pixel landmarks are ever written to disk.**

## Setup (laptop)

```bash
pip install -r ml/requirements.txt
```

## Collection Protocol

- **Same calibration for everyone:** Mount and calibrate the phone once (**Settings -> Calibrate camera**), and keep the exact same stand position and bed ROI across all subjects.
- **Consent & privacy:** Obtain verbal consent from each volunteer. Use anonymous subject IDs only (`S01`..`S12`), never names.
- **Per subject (~15 clips, ~12 min total):**
  - `SUPINE`, `LEFT`, `RIGHT` x (`NORMAL` light / `NONE` cover) — 3 clips
  - `SUPINE`, `LEFT`, `RIGHT` x (`DIM` light / `NONE` cover) — 3 clips
  - `SUPINE`, `LEFT`, `RIGHT` x (`NORMAL` light / `SHEET` cover) — 3 clips
  - `SUPINE`, `LEFT`, `RIGHT` x (`BLANKET` cover) — 3 clips
  - `UNCLEAR_SET` (blanket over shoulders, face out of frame, or bystander blocking) — 1 clip
  - `EMPTY_BED` (nobody in bed) — 1 clip
  - `TRANSITION` (slow turn between positions) — 2 clips
- **Natural movement:** Small natural movements during a clip are expected and make the dataset realistic.
- **Recording flow:** Select `Subject`, `Light`, and `Cover`, then tap a label button. After a 3-second countdown beep, Karvat records 1 feature row every 500 ms for 30 s and plays a double beep at the end.

## Export CSVs from the Phone

Option 1 — **In-app Share:** Tap **Share CSV** (current session) or **Share all** on the **Dataset recorder** screen (uses `FileProvider` with zero `INTERNET` permission).

Option 2 — **USB (`adb pull`):**

```bash
mkdir -p ml/data
adb pull /sdcard/Android/data/karvat.app/files/datasets/. ml/data/
```

## Validate Dataset Coverage

```bash
python ml/check_dataset.py ml/data
```

This validates the 30-column CSV header (including `side_sign` and `extra_rotation_deg`), prints row counts per `subject x label x light x cover`, missing-feature rates, non-`OK` quality rates by cover type, checks camera setup consistency across sessions, and writes `ml/out/dataset_summary.csv`.
