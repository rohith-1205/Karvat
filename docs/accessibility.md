# Karvat Accessibility Verification Checklist

Manual verification checklist for TalkBack, font scaling, contrast, and non-drag controls on a physical Android phone.

## 1. TalkBack Walk-Through
- [ ] Turn on **Settings -> Accessibility -> TalkBack**.
- [ ] Launch Karvat on a fresh install:
  - [ ] Language buttons announce `"English"`, `"தமிழ்"`, `"हिन्दी"` and selected state.
  - [ ] Guide illustrations announce `"Illustration for guide step N"`.
  - [ ] Headings on Guide, Consent, Settings, and Help navigate properly via TalkBack heading rotor.
- [ ] On **MonitorScreen**:
  - [ ] Problem alert banners announce immediately (`LiveRegionMode.Assertive`).
  - [ ] Posture and status cards include symbol + text (never color alone).
  - [ ] All interactive buttons (`Confirm`, `Pause`, `Snooze`, `Settings`, `Help`, `Recalibrate`) are ≥ 48 dp tall.
- [ ] On **CalibrateScreen (Step 2 — Mark the bed)**:
  - [ ] Select corner (`Top left`, `Top right`, `Bottom right`, `Bottom left`) without dragging.
  - [ ] Arrow buttons announce `"Move selected corner left/up/down/right"` and visibly move the corner.

## 2. Font Size 200% & Longer Scripts (Tamil / Hindi)
- [ ] Set **Display & text size -> Font size** to maximum (200%).
- [ ] Walk through **Guide -> Consent -> Settings -> Help -> Monitor** in **English**, **Tamil (`தமிழ்`)**, and **Hindi (`हिन्दी`)**.
- [ ] Confirm screens scroll cleanly and no primary button labels are clipped vertically.

## 3. Contrast & Reduced Motion
- [ ] Verify secondary/muted text (`TextSecondary #B4C3D9`, `TextMuted #94A6C0`, `PostureGrey #94A3B8`) stays readable against `#070B14`, `#0F1626`, and `#162036` (all ≥ 4.5:1).
- [ ] Enable **Remove animations** in Android Accessibility settings and verify Karvat remains fully usable without jarring motion.

## 4. Offline Voice Fallback
- [ ] Switch to **Tamil** or **Hindi** on a phone without that offline voice installed.
- [ ] Confirm Settings displays `"Tamil voice not installed — speaking English"` (or Hindi equivalent) with an **Open speech settings** button.
