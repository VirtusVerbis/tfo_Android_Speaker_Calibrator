# Device QA checklist (MVP / fidelity gate)

Run on a **physical device** (API 28+) before treating the fidelity track as validated.

## Build

- [ ] `gradlew.bat :app:assembleDebug` succeeds
- [ ] `gradlew.bat :app:testDebugUnitTest` succeeds

## Phase 0–2 (MVP)

- [ ] FGS shows **Sound Profile is active** while tuning runs
- [ ] **Calibrate** completes; profile saved; charts populate
- [ ] With calibration **on**, tone clearly differs from **off** at matched level (A/B)
- [ ] **Refit** after voicing change updates apply
- [ ] **Fuller bass** / **deep bass** / **loudness** toggles audible where device supports effects

## Fidelity regression (after roadmap land)

- [ ] Equalizer chart shows **designed** vs **applied (DP)** traces when they diverge
- [ ] Loudness at low media volume lifts bass/mid without clicks (contour + ramp)
- [ ] **Check** → **Improve** only enabled on pass/warning; coefficients reload
- [ ] Deep bass off during calibrate/check; on during normal listening
- [ ] Switch **profile slot** (mono/dual/hybrid) without glitching apply
- [ ] Ambient noise gate blocks calibrate in noisy room

Record device model, Android version, and whether `DynamicsProcessing` attached (Diagnostics screen).