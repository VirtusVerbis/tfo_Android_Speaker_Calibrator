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

## M1–M3 playback roadmap gates

### Standard A/B protocol (use for M1/M2/M3 sign-off)

- Fixed **Playing calibration** slot (note which: Single / L+R / Main+ear)
- **Sound profile** expanded: calibration **on** for test; **loudness compensation off**, **deep bass off**, **Louder (makeup)** unchanged during slot/compare tests unless testing M2
- Foreground tuning service running; tap slot after install if EQ silent
- Same media **volume** index and reference track (vocals + snare recommended)
- Capture before major changes: equalizer screenshot (solid + dashed) + one-line listening note

### M1 exit (DP-native PreEQ)

- [ ] Equalizer **dashed (applied)** closer to **solid (designed)** ~500 Hz–8 kHz vs pre-M1 baseline
- [ ] Level-matched cal **on** vs **off**: clearer vocals, not harsher
- [ ] One recalibrate after M1 build; dashed tracks improved vs old profile on same device

### M2 exit (loudness contour)

- [ ] Media volume **~15%** and **~40%**: loudness **on** sounds fuller (spectral), not only louder vs off
- [ ] Media volume **~70%**: loudness on without obvious pumping vs off
- [ ] Toggling loudness does not change PreEQ calibration character (PostEQ + gain only)
- [ ] M1 exit still passes

### MBC (Matched makeup)

- [ ] With **Louder (Matched)** makeup, hot track less harsh than with MBC fallback (Diagnostics: MBC on)
- [ ] **Protected** makeup: no obvious compression pumping at ~40% media volume

### M3 exit (measure + deep bass)

- [ ] Diagnostics shows **Active profile measure:** `aaudio` or `java` matching device capability
- [ ] Two back-to-back calibrations (same room, volume): midband within **1 dB RMSE** (`measurement_midband_rmse_json` on saved `measurement` blobs, or subjective OK if noisy)
- [ ] Deep bass **on**: more body; vocals still intelligible with M1 profile
- [ ] Calibration log indicates **AAudio** when native library loaded, else Java IO
- [ ] Repeated **Check calibration** (tuning service on, loudness on): test tones should be steady level run-to-run (loudness contour is bypassed during check)
- [ ] M1 + M2 exit still pass