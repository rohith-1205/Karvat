#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

APK_PATH="app/build/outputs/apk/release/app-release.apk"
ASSETS_DIR="app/src/main/assets"
RESULTS_ROWS=()

pass() {
  RESULTS_ROWS+=("PASS | $1 | $2")
}

fail() {
  echo "RELEASE GATE FAILED [$1]: $2" >&2
  exit 1
}

echo "==> Building release APK..."
./gradlew :app:assembleRelease || fail "Build" "assembleRelease failed"
[[ -f "$APK_PATH" ]] || fail "Build" "Missing $APK_PATH"
pass "Release APK" "$APK_PATH ($(du -h "$APK_PATH" | cut -f1))"

# 1. Permissions check
echo "==> Checking merged manifest permissions..."
if command -v apkanalyzer >/dev/null 2>&1; then
  PERMS="$(apkanalyzer manifest permissions "$APK_PATH")"
elif command -v aapt2 >/dev/null 2>&1; then
  PERMS="$(aapt2 dump permissions "$APK_PATH" | awk -F"'" '/uses-permission:/ {print $2}')"
else
  fail "Permissions" "Neither apkanalyzer nor aapt2 found on PATH"
fi

echo "$PERMS" | grep -qx "android.permission.INTERNET" && fail "Permissions" "android.permission.INTERNET is present!"
echo "$PERMS" | grep -qx "android.permission.POST_NOTIFICATIONS" && fail "Permissions" "POST_NOTIFICATIONS declared but app posts no notifications"

while IFS= read -r perm; do
  [[ -z "$perm" ]] && continue
  case "$perm" in
    android.permission.CAMERA|android.permission.VIBRATE) ;;
    *) fail "Permissions" "Unexpected permission: $perm" ;;
  esac
done <<< "$PERMS"
pass "Permissions" "Only CAMERA and VIBRATE; no INTERNET"

# 2. Model checks (metadata-based)
echo "==> Checking model assets & ModelPolicy..."
MODEL_ASSET="$ASSETS_DIR/posture_lr.json"
if [[ -f "$MODEL_ASSET" ]]; then
  [[ -f "docs/results/model.md" ]] || fail "Model" "posture_lr.json exists but docs/results/model.md is missing"
  ./gradlew :core:test --tests "*ModelPolicy*" --tests "*ParityTest*" || fail "Model" "ModelPolicy or ParityTest failed"
  pass "Model" "posture_lr.json passed ModelPolicy and ParityTest"
else
  grep -qx "Model: Rules v0" README.md || fail "Model" "No posture_lr.json; README.md must contain 'Model: Rules v0'"
  pass "Model" "Shipping Rules v0 only"
fi

# 3. Debug-only code absent from release dex
echo "==> Checking release DEX for debug-only classes..."
if command -v apkanalyzer >/dev/null 2>&1; then
  DEX_CLASSES="$(apkanalyzer dex packages "$APK_PATH")"
  echo "$DEX_CLASSES" | grep -E "DatasetScreen|TrialLogger|FakePostureSource" && \
    fail "DebugCode" "Debug-only class found in release DEX"
  pass "Release DEX" "No DatasetScreen, TrialLogger, or FakePostureSource"
else
  fail "Release DEX" "apkanalyzer not found on PATH"
fi

# 4. No image/video files in assets
echo "==> Checking assets for image/video files..."
MEDIA_FILES="$(find "$ASSETS_DIR" -type f \( -iname "*.png" -o -iname "*.jpg" -o -iname "*.jpeg" -o -iname "*.webp" -o -iname "*.mp4" -o -iname "*.mov" \) 2>/dev/null || true)"
[[ -z "$MEDIA_FILES" ]] || fail "Assets" "Unexpected media files in $ASSETS_DIR: $MEDIA_FILES"
pass "Assets" "No image/video files in $ASSETS_DIR"

# 5. Offline voice record
echo "==> Checking offline voice record..."
if [[ -f "docs/results/voice.md" ]]; then
  VOICE_SUMMARY="$(head -n 5 docs/results/voice.md | tr '\n' ' ')"
  pass "Offline Voice" "$VOICE_SUMMARY"
else
  pass "Offline Voice" "docs/results/voice.md not present yet (Not measured yet)"
fi

# 6. Full unit test suite
echo "==> Running ./gradlew test..."
./gradlew test || fail "Tests" "./gradlew test failed"
pass "Unit Tests" "./gradlew test passed"

echo ""
echo "================ RELEASE GATE SUMMARY ================"
printf "%-6s | %-16s | %s\n" "STATUS" "CHECK" "DETAILS"
printf "%-6s-+-%-16s-+-%s\n" "------" "----------------" "------------------------------"
for row in "${RESULTS_ROWS[@]}"; do
  IFS='|' read -r s c d <<< "$row"
  printf "%-6s | %-16s | %s\n" "$s" "$c" "$d"
done
echo "======================================================"
