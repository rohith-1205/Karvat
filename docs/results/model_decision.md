# Model Decision

- **Default classifier:** `Rules v0`
- **reportLeftRight:** `false` (reports `SIDE`; caregiver picks left/right)
- **Reason:** No volunteer-trained `posture_lr.json` is shipped in `app/src/main/assets/` (only synthetic fixtures exist in `ml/out/synthetic/`). Per `ModelPolicy`, LR v1 is enabled only when a real-subject model passes held-out balanced accuracy thresholds (`>= 0.85` for left/right). Until real volunteer data is collected and passes `ModelPolicy`, Karvat ships `Rules v0`.
