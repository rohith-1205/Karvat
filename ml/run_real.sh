#!/usr/bin/env bash
set -euo pipefail

# One-command pipeline to validate tonight's real volunteer CSVs and train/export the production model.
DATA_DIR="${1:-ml/data}"

if [ ! -d "$DATA_DIR" ] || [ -z "$(find "$DATA_DIR" -maxdepth 1 -name '*.csv' -print -quit)" ]; then
  echo "ERROR: No CSV files found in $DATA_DIR"
  echo "Pull CSVs from the phone first: adb pull /sdcard/Android/data/karvat.app/files/datasets/. ml/data/"
  exit 1
fi

echo "==> Step 1: Validating dataset coverage in $DATA_DIR"
python ml/check_dataset.py "$DATA_DIR"

echo "==> Step 2: Training LR v1 (LOSO CV), generating docs/results/model.md, exporting posture_lr.json and parity_cases.csv"
python ml/train_eval.py \
  --data-dir "$DATA_DIR" \
  --out-dir docs/results \
  --report-md docs/results/model.md \
  --model-out app/src/main/assets/posture_lr.json \
  --parity-out core/src/test/resources/parity_cases.csv

echo "==> Step 3: Running :core posture unit tests (including ParityTest)"
./gradlew :core:test --tests "karvat.core.posture.*"

echo "Done! Review docs/results/model.md and update PostureConfig.kt / default model preference if needed."
