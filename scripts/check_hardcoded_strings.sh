#!/usr/bin/env bash
set -euo pipefail

# Checks newly localized screens for accidental hard-coded Text("...") literals.
# Debug-only files and legacy screens being incrementally migrated are excluded explicitly.
TARGETS=(
  "app/src/main/kotlin/karvat/app/ui/OnboardingGuideScreen.kt"
  "app/src/main/kotlin/karvat/app/ui/HelpScreen.kt"
  "app/src/main/kotlin/karvat/app/ui/ConsentScreen.kt"
)

FOUND=0
for f in "${TARGETS[@]}"; do
  if [[ -f "$f" ]]; then
    if grep -nE 'Text\("[^"]+"' "$f"; then
      echo "ERROR: Hard-coded Text(\"...\") found in $f"
      FOUND=1
    fi
  fi
done

if [[ "$FOUND" -ne 0 ]]; then
  exit 1
fi
echo "OK: No hard-coded Text(\"...\") literals in localized screens."
