# tfo Speaker Calibrator

<img src="docs/screenshot.png" alt="tfo Speaker Calibrator showing spectrum, graphic EQ, and frequency response" width="234">

Sideloaded Android port of **Omarchy Speaker Calibrator** by [thefreshoffice](https://github.com/thefreshoffice). The original project lives at:

**https://github.com/thefreshoffice/omarchy-speaker-calibrator**

Credit for the measurement, fitting, check/improve, and related DSP belongs to thefreshoffice. This app copies those Python modules (MIT) and wraps them in an Android UI, measurement path, and system-wide apply service. Root is not required.

The app measures the built-in speaker(s) with the device microphone, fits a protective parametric EQ, and applies it system-wide through a foreground service.

## Tested devices

This app has been tested on **Redmagic 11 Air** and **Realme 7**. Microphone capture, `DynamicsProcessing`, OEM audio DSP, and AAudio behavior vary by phone. Re-test calibration, check/improve, and audible apply on your own device.

## What it does

- Measure and fit profiles for single-speaker, dual L+R, and dual main + earpiece layouts (Auto detect, with a manual override)
- Save one calibration per layout slot and switch among saved slots without re-measuring
- Apply EQ on session 0 while a **Sound Profile is active** notification is showing
- Level-matched calibration on/off, fuller bass, deep bass, volume-following loudness, and makeup (Protected / Balanced / Matched)
- Voicing (Neutral / Warm) with refit from the last measurement
- Check calibration and improve from a passing or warning check
- Charts for measured response, designed vs applied EQ, and a live graphic equalizer
- Diagnostics for mic path, measurement I/O, Python, and session-0 attach, including EQ reload

## Compared with the reference repo

Reference: [omarchy-speaker-calibrator](https://github.com/thefreshoffice/omarchy-speaker-calibrator) by thefreshoffice (Omarchy / PipeWire laptop plugin).

### Same as the reference

- Built-in microphone measurement of the speakers, with automatic sweep-level search
- Protective parametric EQ fit: cuts preferred, high-pass where the speaker rolls off, quality gates on the measurement
- **Calibration** on/off with level-matched bypass so only the tone changes
- **Fuller bass**, **Deep bass**, volume-following **Loudness**, and louder makeup
- Voicing Neutral / Warm (upstream calls Neutral “Flat”), then **Refit** from the last measurement with no new sweeps
- **Check calibration** and **Improve from check**
- Measured-response and equalizer charts
- Local profiles stored on the device
- Measurement, fit, levels, I/O, and share-schema Python from the upstream repo

### Different on Android

| Topic | Reference (Omarchy) | This app |
| --- | --- | --- |
| Platform | Laptop plugin; PipeWire / LSP equalizer | Sideloaded Android app; session-0 `DynamicsProcessing` |
| What you hear | Designed biquad chain on the calibrated sink | DP PreEQ shelves sampled from that chain; charts show designed vs applied |
| Fit target | Ideal biquad response | Same fit, then `dp32` refine so the applied DP curve stays honest |
| Speakers | Laptop outputs, with device pickers | Phone layouts: Single, Dual L+R, Dual main + earpiece, plus Auto |
| Saved profiles | Last ten calibrations, pin, delete, switch from a list | One profile per layout slot (Single / L+R / Main+ear) |
| Microphone | Built-in or external; optional three-position measure | Built-in phone mic only; one listening position |
| Deep bass | Full bankstown harmonic DSP in PipeWire | BassBoost-style proxy from the measured knee |
| Loudness / makeup names | Clean / Balanced / Loud | Protected / Balanced / Matched |
| Check result | Score out of 100 when the check is conclusive | Pass / warning / fail, dB from plan, and closer-to-target percent |
| Channel balance | User control; needs an external mic at the listening position | No UI control. Hybrid layout may auto-trim; built-in mics stay conservative |
| Sharing | Export/import files, community registry for the same model | Profiles stay on the phone |
| Android-only | — | Foreground service, Diagnostics and EQ reload, live graphic EQ / spectrum, unprocessed-mic warning, AAudio or Java capture |
| Volume during measure | Plugin sets hardware speaker and mic levels, then restores them | User sets media volume; the app searches sweep level from there |
| OEM audio | Laptop PipeWire path | Vendor DSP (Dolby, Dirac, and similar) can color measure and apply; other EQ apps can take session 0 |

## Requirements

- Android 9 (API 28) or later
- A physical device with a built-in speaker and microphone
- Microphone permission; notification permission on Android 13+
- `DynamicsProcessing` on the built-in speaker path (see Diagnostics if EQ does not attach)

## Install and use

1. Open this repository in Android Studio and build the debug APK (**Build → Build Bundle(s) / APK(s) → Build APK(s)**). See [Build](#build) for SDK requirements and the output path. You can also install an existing `app-debug.apk`.
2. Sideload the APK. This project is not distributed on the Play Store.
3. Open the app, grant microphone access, and tap **Start tuning service**.
4. Choose speaker layout. If Auto cannot decide, pick Single or Dual before calibrating.
5. Set media volume to a usual listening level, keep the room quiet, and tap **Calibrate speakers**.
6. Expand **Sound profile** to toggle calibration and other listening options. Change voicing, then tap **Refit with these settings**.
7. Use **Check calibration** / **Improve from check** after a successful fit. Use **Diagnostics** if music sounds uncorrected.

Turn off Dolby, DTS, and similar system sound enhancements for cleaner measurement and apply.

## Known limitations

- Calibration targets built-in speakers. Headphone and Bluetooth output are not supported; Bluetooth may bypass session-0 effects.
- OEM DSP (Dolby, Dirac, and similar) can color measurement and playback. The app cannot bypass vendor processing.
- Other EQ apps can take session 0. Diagnostics can reload the profile and re-attach `DynamicsProcessing`.
- The `DynamicsProcessing` limiter approximates the upstream −1 dBFS safety ceiling. Android has no LSP-style lookahead.
- Deep bass uses a BassBoost-style proxy driven by the measurement knee. Sideloaded apps cannot run full per-sample bankstown DSP on the global mix.
- Some devices do not expose an unprocessed microphone. The app warns and can still calibrate after you acknowledge the risk; vendor DSP may color the result.
- Auto layout detection is a channel-count heuristic. Confirm Single vs Dual when the phone’s speaker layout is unusual.

Out of scope: Play Store distribution, root, per-app content loudness matching, and podcast/speech AGC.

## Build

Needs Android Studio (or a command-line SDK) with SDK 35, NDK/CMake, and JDK 17.

1. Open this repository in Android Studio (**File → Open**) and let Gradle sync finish. The first build downloads Chaquopy Python wheels (`numpy`, `scipy`).
2. Run the **app** configuration on a physical device. Speaker calibration needs a real mic and speaker.
3. Or from a terminal:

```bat
gradlew.bat :app:assembleDebug
```

```bash
./gradlew :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

Unit tests:

```bat
gradlew.bat :app:testDebugUnitTest
```

## Architecture

```
UI (Compose) → TuningForegroundService → DynamicsProcessing (session 0)
                    ↓                         + BassBoost / JNI deep bass
              Chaquopy → calibration_*.py
                    ↑
         MeasurementAudioIo (AAudio or AudioTrack/Record)
```

Python starts on measure, fit, refit, and check. Idle apply does not keep the calibration engine busy.

## Upstream DSP

Original code: [thefreshoffice/omarchy-speaker-calibrator](https://github.com/thefreshoffice/omarchy-speaker-calibrator) (MIT).

Python modules under `app/src/main/python/` are copied from that project (vendored at `vendor/omarchy-speaker-calibrator`). See [`docs/UPSTREAM.md`](docs/UPSTREAM.md).

Further notes:

- [`docs/FIDELITY.md`](docs/FIDELITY.md) — designed vs applied EQ, loudness, deep bass, measurement I/O
- [`docs/DEVICE_QA.md`](docs/DEVICE_QA.md) — hardware checklist

## License

Application code: MIT (see [`LICENSE`](LICENSE)).

Original Omarchy Speaker Calibrator DSP by thefreshoffice: MIT (see `app/src/main/python/OMARCHY_LICENSE` and [the upstream repo](https://github.com/thefreshoffice/omarchy-speaker-calibrator)).
