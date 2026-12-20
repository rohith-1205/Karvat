<p align="center">
  <img src="docs/assets/karvat_icon_512.png" alt="Karvat app icon" width="120" />
</p>

# Karvat

Private, on-device Android turning assistant that helps caregivers keep bedridden patients on schedule.

## Problem & What It Does

Bedridden patients need regular repositioning (typically every 2 hours) to prevent pressure ulcers, but busy caregivers can lose track of time or whether a turn actually happened. Karvat watches the bed with the phone's camera completely offline, estimates body posture on-device, reminds the caregiver when a turn is due, and logs confirmed turns in local history.

## Screenshots & Demo

- `[Screenshot placeholder: Consent & Care Plan]`
- `[Screenshot placeholder: Calibration & Live Monitor]`
- `[Screenshot placeholder: Turn Reminder & Confirmation]`
- `[Screenshot placeholder: History & Stats]`
- `[Demo GIF placeholder: Full bedside turning flow]`

## Architecture

```mermaid
flowchart TD
    A["1. CameraX (Preview + ImageAnalysis)"] --> B["2. MediaPipe Pose Landmarker (33 keypoints)"]
    B --> C["3. FeatureExtractor + QualityGate"]
    C --> D["4. Classifier (Rules v0 / LR v1 via ModelPolicy)"]
    D --> E["5. Temporal Debouncer + UnclearTracker"]
    E --> F["6. CareEngine State Machine"]
    F --> G["7. Compose UI + Room History + Offline TTS/Haptics"]
```

The `CareEngine` state machine tracks the active care plan, elapsed time since the last confirmed turn, and debounced posture observations (`SUPINE`, `SIDE`, `LEFT`, `RIGHT`, `UNCLEAR`). When the turning interval elapses, it moves to due/overdue and triggers an offline spoken reminder and vibration. When a posture change is observed, it prompts the caregiver to confirm.

> **Only a caregiver's confirmation resets the turning clock. An unclear view never does.**

## Model

Model: Rules v0

`ModelPolicy` selected `Rules v0` (`reportLeftRight = false`; reports `SIDE` and the caregiver picks left/right) because no volunteer-trained `posture_lr.json` is shipped in `app/src/main/assets/` (see [docs/results/model_decision.md](docs/results/model_decision.md)).

## Results

All numbers trace to [docs/results/validation.md](docs/results/validation.md), [docs/results/model_decision.md](docs/results/model_decision.md), and [docs/results/voice.md](docs/results/voice.md).

| Metric | Value | Source |
|---|---|---|
| Phone model | Not measured yet | `docs/results/validation.md` |
| Supine-vs-side held-out accuracy | Not measured yet (shipping Rules v0) | `docs/results/model_decision.md` |
| Left/right decision | `false` (`SIDE` + caregiver picks side) | `docs/results/model_decision.md` |
| Blanket → unclear rate | Not measured yet | `docs/results/validation.md` |
| Turn detection (x/N) & latency (mean / max) | Not measured yet | `docs/results/validation.md` |
| False prompts per 20-min session | Not measured yet | `docs/results/validation.md` |
| Fail-safe clock resets | 0 | `docs/results/validation.md` |
| Inference p50 / p95 ms (CPU) | Not measured yet | `docs/results/validation.md` |
| Inference p50 / p95 ms (GPU) | Not measured yet | `docs/results/validation.md` |
| Battery drain (pp/hr, not charging) | Not measured yet | `docs/results/validation.md` |
| Battery temperature | Not measured yet | `docs/results/validation.md` |
| Highest device thermal status | Not measured yet | `docs/results/validation.md` |

## Privacy Proof

```bash
apkanalyzer manifest permissions app/build/outputs/apk/release/app-release.apk
# Expected output:
# android.permission.CAMERA
# android.permission.VIBRATE
```

Karvat has no `INTERNET` permission. Spoken reminders use only offline voices installed on the phone; if none is available, Karvat uses on-screen and vibration alerts.

## Offline Voice

Verified offline languages (from [docs/results/voice.md](docs/results/voice.md)): None verified yet.

## Known Limits

- Thick blankets can obscure landmarks and trigger `UNCLEAR`.
- Darkness is not supported (no infrared camera).
- Left/right side cannot be reliably distinguished from a single camera angle under `Rules v0`.
- Prone posture is not supported.
- The app must stay open (no background monitoring yet).
- Small dataset (no volunteer-trained model shipped yet).
- Spoken reminders depend on offline TTS voices installed on the phone.

## Why Native Kotlin

We moved from React Native (Round 1) to native Kotlin + Jetpack Compose so CameraX `ImageAnalysis` frames stay in-memory without JS-bridge serialization overhead. MediaPipe Tasks Vision runs directly on `Bitmap` buffers with deterministic lifecycle and thermal control. Pure-Kotlin `:core` logic is unit-tested on the JVM without an emulator.

## How to Build, Test, and Release-Check

```bash
# Run all unit tests
./gradlew test

# Build release APK
./gradlew :app:assembleRelease

# Install release APK onto a connected phone
adb install -r app/build/outputs/apk/release/app-release.apk

# Run the release gate
bash scripts/release_check.sh
```

## Roadmap

- Foreground camera service for background monitoring
- Encryption at rest for local Room history
- NPU delegate on the iQOO 16
- Native-speaker-verified Tamil and Hindi offline voices
- Care-home multi-bed dashboard

## Team

- Rohith S — Team Leader
- Sanjay Krishnaa S I — Member
- Thilak Sujan K S — Member
