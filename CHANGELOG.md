# Changelog

## 1.0.0 (v1.0-prototype)

- Complete on-device posture pipeline (CameraX + MediaPipe `pose_landmarker_lite.task`, `Rules v0` default via `ModelPolicy`).
- `CareEngine` state machine with caregiver-only clock reset and `UNCLEAR` fail-safe.
- Offline-only TTS reminders with vibration fallback, Room turn history, `PerfMonitor`, and `ThermalGovernor`.
- Release build configured with R8 minification (`app/proguard-rules.pro`), `AboutScreen`, and `scripts/release_check.sh` release gate.
