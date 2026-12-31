# tfo Android Speaker Calibrator

Sideloaded Android port of [omarchy-speaker-calibrator](https://github.com/thefreshoffice/omarchy-speaker-calibrator): measure the device speaker(s) with the built-in microphone, fit a protective parametric EQ, and apply it system-wide via a foreground service (no root).

## Scope

- Mono and dual-speaker layouts (auto-detect + manual override)
- Measurement, fit, check/improve, profile library (port in progress)
- User tuning options aligned with upstream: calibration on/off (level-matched bypass), live fuller bass + louder makeup (variant relevel), voicing + refit, deep bass (BassBoost + JNI scaling), volume-following loudness (media volume polling)
- **Not** in scope: Play Store distribution, root, per-app content loudness matching, podcast/speech AGC

## Known limitations

- `DynamicsProcessing` limiter approximates upstream −1 dBFS safety; no LSP-style lookahead on Android.
- Calibration targets built-in speakers only; headphone/BT output is not supported.

## Implementation plan

**Resume in the IDE:** read [`docs/PLAN.md`](docs/PLAN.md) for phased tasks, architecture, current status, and MVP definition.

## Upstream DSP

Python modules under `app/src/main/python/` are copied from `vendor/omarchy-speaker-calibrator` (MIT). See `docs/UPSTREAM.md`.

## Build

1. Open **`d:\tfs_android_spkr_calib`** in Android Studio (**File → Open**). Android Studio will offer to create the Gradle wrapper if `gradlew` is missing.
2. Let Gradle sync finish; Chaquopy downloads Python wheels on the first build.
3. Run the **app** configuration on a physical device (API 28+; speaker calibration needs a real mic and speaker).

From a terminal (after wrapper exists): `gradlew.bat :app:assembleDebug`

## Architecture (target)

```
UI (Compose) → TuningForegroundService → DynamicsProcessing (session 0)
                    ↓
              Chaquopy → calibration_*.py
```

## License

Application code: TBD. Upstream DSP: MIT (see `app/src/main/python/OMARCHY_LICENSE`).
