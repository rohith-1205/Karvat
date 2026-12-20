#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

if [[ -n "${ANDROID_HOME:-}" && -d "$ANDROID_HOME/cmdline-tools/latest/bin" ]]; then
  export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
elif [[ -n "${ANDROID_SDK_ROOT:-}" && -d "$ANDROID_SDK_ROOT/cmdline-tools/latest/bin" ]]; then
  export PATH="$ANDROID_SDK_ROOT/cmdline-tools/latest/bin:$PATH"
fi

SIGNED_APK_PATH="app/build/outputs/apk/release/app-release.apk"
UNSIGNED_APK_PATH="app/build/outputs/apk/release/app-release-unsigned.apk"
MAPPING_PATH="app/build/outputs/mapping/release/mapping.txt"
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
if [[ -f "$SIGNED_APK_PATH" ]]; then
  APK_PATH="$SIGNED_APK_PATH"
elif [[ -f "$UNSIGNED_APK_PATH" ]]; then
  APK_PATH="$UNSIGNED_APK_PATH"
else
  fail "Build" "Missing release APK ($SIGNED_APK_PATH or $UNSIGNED_APK_PATH)"
fi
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
echo "$PERMS" | grep -qx "android.permission.ACCESS_NETWORK_STATE" && fail "Permissions" "android.permission.ACCESS_NETWORK_STATE is present!"
echo "$PERMS" | grep -qx "android.permission.ACTIVITY_RECOGNITION" && fail "Permissions" "android.permission.ACTIVITY_RECOGNITION should not be declared!"

while IFS= read -r perm; do
  [[ -z "$perm" ]] && continue
  case "$perm" in
    android.permission.CAMERA|\
    android.permission.VIBRATE|\
    android.permission.FOREGROUND_SERVICE|\
    android.permission.FOREGROUND_SERVICE_CAMERA|\
    android.permission.POST_NOTIFICATIONS|\
    android.permission.RECEIVE_BOOT_COMPLETED) ;;
    # Merged automatically by androidx.core (signature-level internal permission, not network/dangerous).
    karvat.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION) ;;
    *) fail "Permissions" "Unexpected permission: $perm" ;;
  esac
done <<< "$PERMS"
pass "Permissions" "CAMERA, VIBRATE, FGS_CAMERA, POST_NOTIFICATIONS, BOOT only; no INTERNET"

# 2. Model checks (metadata-based)
echo "==> Checking model assets & ModelPolicy..."
MODEL_ASSET="$ASSETS_DIR/posture_lr.json"
if [[ -f "$MODEL_ASSET" ]]; then
  [[ -f "docs/results/model.md" ]] || fail "Model" "posture_lr.json exists but docs/results/model.md is missing"
  ./gradlew :core:test --tests "*ModelPolicy*" --tests "*ParityTest*" || fail "Model" "ModelPolicy or ParityTest failed"
  pass "Model" "posture_lr.json passed ModelPolicy and ParityTest"
else
  tr -d '\r' < README.md | grep -qx "Model: Rules v0" || fail "Model" "No posture_lr.json; README.md must contain 'Model: Rules v0'"
  pass "Model" "Shipping Rules v0 only"
fi

# 3. Debug-only code absent from release R8 mapping
echo "==> Checking R8 mapping.txt for original debug-only class names..."
[[ -f "$MAPPING_PATH" ]] || fail "DebugCode" "Missing R8 mapping file at $MAPPING_PATH"
DEBUG_ONLY_REGEX='karvat\.app\.debug\.(DatasetScreen|DatasetScreenKt|DatasetModels|DatasetSchema|DatasetCsvStore|DatasetFileProvider|DatasetRoute|TrialScreen|TrialScreenKt|TrialModels|TrialCsvStore|TrialLoggerRoute|BeepHelper)([^A-Za-z0-9_]|$)'
if grep -E "$DEBUG_ONLY_REGEX" "$MAPPING_PATH"; then
  fail "DebugCode" "Debug-only class found in R8 $MAPPING_PATH"
fi
pass "R8 Mapping" "No debug-only Dataset/Trial/BeepHelper classes in mapping.txt"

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

# 6. Full unit test suite (includes InputSourcePolicyTest verifying release hides Fake input)
echo "==> Running ./gradlew test..."
./gradlew test || fail "Tests" "./gradlew test failed"
pass "Unit Tests" "./gradlew test passed (including InputSourcePolicyTest)"

echo ""
echo "================ RELEASE GATE SUMMARY ================"
printf "%-6s | %-16s | %s\n" "STATUS" "CHECK" "DETAILS"
printf "%-6s-+-%-16s-+-%s\n" "------" "----------------" "------------------------------"
for row in "${RESULTS_ROWS[@]}"; do
  IFS='|' read -r s c d <<< "$row"
  printf "%-6s | %-16s | %s\n" "$s" "$c" "$d"
done
echo "======================================================"
