# Karvat Architecture

Karvat is split into two Gradle modules:

- **`:core` (pure Kotlin):** `Config`, domain models (`Posture`, `Quality`, `Landmark`, `PoseFrame`, `PostureObservation`, `CarePlan`), `FeatureExtractor`, `QualityGate`, `RuleClassifier`, `LrClassifier`, `ModelPolicy`, `Debouncer`, `UnclearTracker`, `CareEngine`, `FailurePolicy`, and `ThermalGovernor`.
- **`:app` (Android):** CameraX (`CameraController`, `FrameThrottler`), MediaPipe (`MediaPipePoseEngine`), Room persistence (`KarvatDb`, `KarvatRepository`), offline TTS & haptics (`Speaker`, `VoiceSelector`, `Haptics`), `PerfMonitor`, and Jetpack Compose UI screens.

## Reset Invariant

Only a caregiver's confirmation tap resets the turning clock. An `UNCLEAR` view (e.g., blanket occlusion or low visibility) pauses posture transitions and never resets the clock.
