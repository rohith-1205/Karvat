param(
    [string]$DataDir = "ml\data",
    [string]$Python = "python"
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path -Path $DataDir -PathType Container)) {
    Write-Error "ERROR: Dataset folder not found: $DataDir`nPull CSVs from the phone first: adb pull /sdcard/Android/data/karvat.app/files/datasets/. ml/data/"
    exit 1
}

$csvFiles = Get-ChildItem -Path $DataDir -Filter "*.csv" -File | Where-Object { $_.Name -ne "dataset_summary.csv" }
if (-not $csvFiles -or $csvFiles.Count -eq 0) {
    Write-Error "ERROR: No CSV files found in $DataDir`nPull CSVs from the phone first: adb pull /sdcard/Android/data/karvat.app/files/datasets/. ml/data/"
    exit 1
}

Write-Host "==> Step 1: Validating dataset coverage in $DataDir"
& $Python ml\check_dataset.py $DataDir
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "==> Step 2: Training LR v1 (LOSO CV), generating docs/results/model.md, exporting posture_lr.json and parity_cases.csv"
& $Python ml\train_eval.py `
    --data-dir $DataDir `
    --out-dir docs\results `
    --report-md docs\results\model.md `
    --model-out app\src\main\assets\posture_lr.json `
    --parity-out core\src\test\resources\parity_cases.csv
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "==> Step 3: Running :core posture unit tests (including ParityTest)"
.\gradlew.bat :core:test --tests "karvat.core.posture.*"
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "Done! Review docs/results/model.md and update PostureConfig.kt / default model preference if needed."
