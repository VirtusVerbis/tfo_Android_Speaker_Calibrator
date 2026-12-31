# TFS Android Speaker Calibrator — implementation plan

Use this document to resume work in the IDE. Update checkboxes and the **Current phase** section as you go.

**Repository:** `d:\tfs_android_spkr_calib`  
**Upstream reference:** `vendor/omarchy-speaker-calibrator` (MIT)  
**Last plan revision:** 2026-12-29 (FGS “Sound Profile” notification + minimal footprint)

---

## Goals

- Port [omarchy-speaker-calibrator](https://github.com/thefreshoffice/omarchy-speaker-calibrator) behavior to **sideloaded Android** (no root, no Play Store).
- Support **mono and dual-speaker** devices: **auto-detect when reliable**, otherwise the user **must choose** single vs dual via an in-app control (toggle/segmented control; persisted in settings).
- **Measure** with built-in mic → **fit** protective parametric EQ → **apply** system-wide via foreground service + session 0 audio effects where available.
- Preserve upstream **user toggles** and **level-matched calibration on/off** (before/after listening).
- Store **profiles** locally; export/import compatible JSON with upstream safety limits.
- While a sound profile is **applied**, the **FGS tray notification** clearly states that a **Sound Profile is active** (user-visible status, tap to open app).
- Keep **runtime footprint small**: low idle memory and CPU when only applying EQ (no busy loops, no Python resident unless measuring/fitting/refitting).

## Non-goals

- Per-app **content loudness matching** (Spotify vs X/Twitter volume).
- Removing or bypassing OEM DSP (Dolby, DTS, Dirac, etc.).
- Omarchy / PipeWire / QML / systemd integration.
- Play Store compliance work (still use sound engineering; FGS + disclosure is fine for sideload).

---

## Current state (scaffold)

| Done | Item |
|------|------|
| [x] | Git repo, README, `docs/UPSTREAM.md` |
| [x] | Vendor clone under `vendor/omarchy-speaker-calibrator` |
| [x] | Python DSP copied to `app/src/main/python/` + `android_bridge.py` (`ping`, `bypass_level_match_json`) |
| [x] | Chaquopy + numpy/scipy in `app/build.gradle.kts` |
| [x] | Models: `SpeakerLayout`, `PlaybackTuning`, `SpeakerProfile` (stub) |
| [x] | Compose UI: main charts, live toggles, voicing+refit, calibrate block |
| [x] | `TuningForegroundService` + `CompositeApplyEngine` (variant relevel, deep bass, loudness controller) |
| [x] | `android_bridge`: variants, refit, preview, loudness_apply |
| [x] | Playback tuning persisted in DataStore |
| [x] | First successful `assembleDebug` (SDK + CMake deep_bass JNI) |
| [ ] | End-to-end measure → fit → apply → audible A/B (device test — see [`DEVICE_QA.md`](DEVICE_QA.md)) |

**Current phase:** Phase 2 + partial 4–6 landed; device QA for toggles/charts/refit.

---

## Architecture

```
┌─────────────────────────────────────────────────────────────┐
│  Compose UI (MainScreen + future flows)                      │
│  Calibrate │ Profiles │ Tune fit │ Measurement details      │
└──────────────────────────┬──────────────────────────────────┘
                           │
┌──────────────────────────▼──────────────────────────────────┐
│  CalibrationSession (orchestrator, coroutines, state machine) │
│  - layout schedule (mono / L+R)                               │
│  - permissions, foreground while measuring                    │
└───────┬───────────────────────────────┬─────────────────────┘
        │                               │
        ▼                               ▼
┌───────────────┐               ┌───────────────────┐
│ AudioIO       │               │ ProfileRepository │
│ AAudio /      │               │ JSON on disk      │
│ AudioRecord   │               │ pin / list / exp  │
│ UNPROCESSED   │               └───────────────────┘
└───────┬───────┘
        │ PCM sweeps + captures
        ▼
┌───────────────────────────────────────┐
│ CalibrationBridge (Chaquopy)          │
│ android_bridge.py → calibration_*     │
│ measure, fit, check, bypass math      │
└───────────────────┬───────────────────┘
                    │ coefficients + metadata
                    ▼
┌───────────────────────────────────────┐
│ ApplyEngine                           │
│ DynamicsProcessingEngine (session 0)  │
│ + future: DeepBassProcessor (native)  │
│ + VolumeLoudnessController            │
└───────────────────────────────────────┘
        ▲
        │ always-on while tuning enabled
┌───────┴────────┐
│ TuningForegroundService │
└────────────────┘
```

**Key Kotlin packages (existing / planned):**

| Package | Role |
|---------|------|
| `com.tfs.speakercalib.audio` | IO, FGS, DP apply, route listener |
| `com.tfs.speakercalib.dsp` | Chaquopy bridge, coefficient DTOs |
| `com.tfs.speakercalib.data` | **TODO:** `ProfileRepository`, settings DataStore |
| `com.tfs.speakercalib.calibration` | **TODO:** `CalibrationSession`, quality gate UX |
| `com.tfs.speakercalib.model` | Enums + profile structs |
| `com.tfs.speakercalib.ui` | Compose screens |

---

## Upstream mapping (settings → code)

| UI (Omarchy) | Upstream | Android apply |
|--------------|----------|----------------|
| Calibration on/off | `bypass_toggle`, `bypass_level_match_db` | Flat DP + input trim from `calibration_levels` |
| Fuller bass | `BASS_OPTIONS`, `bass_shelf()` | Extra low shelf in PEQ / refit |
| Deep bass | PipeWire bankstown nodes | **Native DSP** before EQ (Phase 4) |
| Loudness | `loudness-tracker.py`, ISO 226 | `AudioManager` volume → contour gains (Phase 4) |
| Louder: Clean/Balanced/Loud | `LOUDNESS_MODES`, `loudness_makeup_db` | Input gain + limiter drive |
| Voicing Flat/Warm | `VOICINGS` | Refit target in `optimize_peq` |
| Channel balance | `estimate_channel_trim` | Per-channel trim; hide if built-in mic |
| Refit with settings | refit without new sweep | Chaquopy on saved measurement |
| Check / Improve | check measurement pass | Same sweep + residual fit |
| Calibrations list | profiles on disk | Room/DataStore + files |

---

## Speaker layout (auto + manual)

Android often does not expose a trustworthy “how many speakers” signal. Layout resolution rules:

1. **Resolved layout** for measurement/fit is **`Mono`**, **`StereoLr`**, or **`StereoHybrid`** (main + earpiece). Hybrid uses `channel_trim=auto` at fit time when applicable.
2. **`Auto`:** run heuristics when implemented (channel count, route id, optional L/R probe). If confidence is **high**, map to Mono or StereoLr for the session.
3. **When Auto cannot decide** (unknown, ambiguous, or heuristics not implemented yet): treat layout as **unresolved**. Show a **Single speaker | Dual speakers** toggle (or segmented control) on the main screen and in the calibrate wizard; **do not start measurement** until the user picks one. Copy should explain that the wrong choice skews the fit.
4. **User override:** the manual control remains available even when Auto succeeds, so the user can correct a bad guess before calibrating.
5. **Persistence:** store the user’s choice (and last successful Auto result) in **DataStore**; embed resolved `speaker_layout` in saved profile JSON.

**UI note:** scaffold uses a dropdown ([`MainScreen` `LayoutPicker`](app/src/main/java/com/tfs/speakercalib/ui/MainScreen.kt)); MVP should evolve to **Single | Dual** toggle for the common path, with Auto as default selection that either resolves silently or prompts the toggle when unresolved.

---

## Foreground service notification

Whenever **`TuningForegroundService`** is running (sound profile apply path is on), show a **persistent, low-importance** notification so the user sees system-wide EQ is engaged.

| Item | Requirement |
|------|----------------|
| **Primary message** | Tray text must indicate **Sound Profile is active** (e.g. notification **title** = `Sound Profile is active`; short **body** optional: tap to open, profile name when known). |
| **When hidden** | Stopping the service (“switch off completely”) removes the notification and releases session 0. |
| **Calibration vs apply** | During measurement, same FGS may run for mic/record policy; copy may add “Calibrating…” as secondary line, but apply idle state stays **Sound Profile is active**. |

**Scaffold gap:** [`strings.xml`](app/src/main/res/values/strings.xml) currently says “Speaker calibration active” — update in Phase 2 when FGS loads a real profile.

Implementation lives in [`TuningForegroundService`](app/src/main/java/com/tfs/speakercalib/audio/TuningForegroundService.kt) (`IMPORTANCE_LOW` channel already appropriate for tray presence without heads-up spam).

---

## Resource footprint (memory & CPU)

Design constraint for all phases: the app should be **quiet at idle** while the profile is applied.

| Area | Guideline |
|------|-----------|
| **FGS idle** | No polling loops. `DynamicsProcessing` holds coefficients in the audio framework; Kotlin side only handles intents, profile/toggle updates, and optional listeners. |
| **Python / Chaquopy** | **Lazy-init** on first calibrate/fit/refit/check — not at `Application.onCreate` for production path if ping can move to debug/diagnostics. **Do not** keep Python loaded while FGS is idle applying EQ only. Tear down or avoid retaining large measurement buffers after fit completes. |
| **Measurement** | Foreground only for the measure window; stream PCM to disk for Chaquopy; avoid holding full multi-minute captures in heap. |
| **Volume loudness (Phase 4)** | Register `STREAM_MUSIC` volume callbacks **only when** loudness compensation toggle is on; unregister when off. Debounce contour updates (no per-frame work). |
| **Deep bass (Phase 4)** | Process only if toggle on; mute/disable during check/measure. |
| **UI** | No background coroutines on main screen except service state / DataStore flows. |
| **Verification (Phase 5)** | Manual check: FGS running, music playing, profile applied — stable memory in Android Studio profiler; no unexpected wakeups. Optional: lightweight benchmark note in diagnostics. |

**Non-goals:** Aggressive process killing; competing with OEM battery “optimization” beyond documenting exemption if needed for FGS.

---

## Phases

### Phase 0 — Tooling & first build

**Exit criteria:** Debug APK installs; `Python: ok` on device.

- [ ] Open project in Android Studio; allow Gradle wrapper generation.
- [ ] Fix any compile errors (`DynamicsProcessing` API quirks per API level).
- [ ] Run on physical device API 28+; confirm Chaquopy imports in `CalibrationBridge.ping()`.
- [ ] Add `local.properties` with `sdk.dir` (gitignored).

### Phase 1 — Measurement & fit (no system EQ yet)

**Exit criteria:** Wizard produces a valid upstream-style profile JSON on disk; fails gracefully on quality gates.

- [ ] `audio/MeasurementAudioIo.kt`: synchronized play + record (AAudio preferred, fallback `AudioTrack` + `AudioRecord`).
- [ ] `AudioSource.UNPROCESSED` / `AAUDIO_INPUT_PRESET_UNPROCESSED`; detect `PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED` and warn.
- [ ] Resolve effective layout before sweeps: `Mono` or `StereoLr` from Auto heuristics **or** user toggle when Auto is unresolved (see **Speaker layout** above).
- [ ] Build sweep buffer per resolved layout (mirror `SweepSpec` + `build_measurement_signal` channel schedule; mono path may use a reduced schedule — define in `android_bridge` or Kotlin).
- [ ] Level search: full upstream probe loop via `search_measurement_level` / `analyse_level_probe` (short play/record rounds from Kotlin); optional lightweight room-idle listen before probes; defer heavy `speakers_playing` parity to Phase 3 if needed.
- [ ] Playback lead: start recording `record_lead_seconds` before sweep playback (required by `analyse_capture`).
- [ ] Extend `android_bridge.py`:
  - `run_measurement_json(pcm_paths_or_bytes, layout, rate)` → measurement dict
  - `fit_profile_json(measurement, voicing, …)` → profile dict
- [ ] `CalibrationSession` state machine + Compose wizard (quiet room, progress, errors); gate start on **resolved** speaker layout (toggle if Auto unknown).
- [ ] `ProfileRepository`: save under `filesDir/profiles/`, load active profile id.
- [ ] Wire **Calibrate speakers** button; remove TODO stub.

**Reference files (vendor):**

- `vendor/omarchy-speaker-calibrator/calibration_dsp.py` — sweeps, analysis
- `vendor/omarchy-speaker-calibrator/calibration_optimizer.py` — fit
- `vendor/omarchy-speaker-calibrator/speaker-calibrate.py` — orchestration ideas (ignore PipeWire)

### Phase 2 — Apply PEQ + level-matched bypass

**Exit criteria:** With service running, user hears clear difference; **Calibration** switch toggles tone without loudness jump.

- [x] `ApplyEngine` interface; flesh out `DynamicsProcessingEngine`:
  - Sample parametric composite at N log-spaced bands → DP PreEQ bands (see Equalizer314-style approach).
  - [x] Limiter tuned (−1 dBFS threshold, ~15 ms attack, postGain 0, high ratio). Android DP has no lookahead vs upstream LSP.
  - [x] Loudness volume ramp (~0.5 dB steps / 20 ms) and pragmatic ISO-style contour on PreEQ while compensation is on.
- [ ] Load active profile in FGS; push coefficients on start and on profile change.
- [ ] Compute `bypass_level_match_db` from profile `fit` via Chaquopy.
- [ ] **Bypass:** flat bands + `setInputGainAllChannelsTo(level_match_db)`; **On:** fitted bands + makeup from `PlaybackTuning.loudnessMakeup`.
- [ ] Sync all `MainScreen` toggles → FGS → `ApplyEngine` (voicing/fuller bass may require **refit** or cached variant — see upstream `level_variant`).
- [ ] FGS notification: **Sound Profile is active** while service runs; refresh body with active profile title when loaded (see **Foreground service notification**).

### Phase 3 — Profiles library & upstream “Tune the fit”

**Exit criteria:** Multiple calibrations, pin/delete, refit, check, improve; export/import validated.

- [ ] Calibrations list UI (last 10, pin, delete, tap to activate).
- [ ] **Tune the fit** screen: voicing, louder triad, channel balance (when allowed), refit, check, improve.
- [x] `android_bridge.py`: `check_calibration_json`, `improve_profile_from_check_json` (minimal UI on main); `refit_json` already wired.
- [ ] Export/import using `calibration_share` validation; SAF or Downloads URI.
- [ ] **Switch off completely:** stop FGS, release session 0, clear notification.
- [ ] `SpeakerLayout` auto-detect heuristics (channel count, route id, optional L/R probe tones); on **low confidence**, leave `Auto` unresolved and require user Single/Dual toggle.

### Phase 4 — Deep bass & volume-following loudness

**Exit criteria:** Toggles audibly work where device allows; muted during check like upstream.

- [ ] `DeepBassProcessor` (JNI/Kotlin): harmonic enhancement from measurement knee (port bankstown logic conceptually from vendor docs / PipeWire graph).
- [ ] `VolumeLoudnessController`: listen to `STREAM_MUSIC` volume; update ISO 226 contour gains in FGS.
- [ ] Mute deep bass during check measurements.

### Phase 5 — Polish & sideload readiness

- [x] Measurement details: **curves** (Profile details screen — measured + EQ charts); filter list, last check score — TODO.
- [ ] Diagnostics screen (DP available?, UNPROCESSED?, active route, OEM disclaimer).
- [ ] Optional: fetch community profiles by `Build.MODEL` (new registry URL; reuse JSON schema).
- [ ] Instrumented test: ping Python; smoke test bypass math.
- [ ] Document known limitations in app (session 0 conflicts, OEM DSP, Bluetooth path).
- [ ] Footprint pass: confirm Python not loaded during apply-only FGS idle; profile/mem checklist in **Resource footprint**.

---

## Data model (target)

**`SpeakerProfile` (app)** should wrap upstream JSON:

```json
{
  "format_version": "...",
  "device": { "manufacturer", "model", "android_route_id", "speaker_layout" },
  "measurement": { ... },
  "fit": { "loudness_loss_db", "net_input_gain_db", "filters", "highpass", ... },
  "meta": { "created_at", "title", "pinned" }
}
```

Store **machine-level** toggles (`deepBass`, `loudnessCompensation`, makeup shortcut) in DataStore separately from per-profile files (matches Omarchy: toggles persist across profile switches).

---

## Fidelity track (F0–F6)

See [`docs/FIDELITY.md`](FIDELITY.md) and [`docs/DEVICE_QA.md`](DEVICE_QA.md).

| Phase | Focus | Status |
|-------|--------|--------|
| F0 | Designed vs applied charts, `FIDELITY.md`, band-edge parity test | Landed |
| F1 | Level search, ambient gate, UNPROCESSED UX, mic cal path, lazy Python | Landed (AAudio native optional later) |
| F2 | `calibration_dp_playback.py`, dp32 refit, PreEQ/PostEQ split, channel trim | Landed |
| F3 | Check/improve UX, ProfileDetails last check, inconclusive when session-0 mismatch | Landed |
| F4 | bankstown reference in `deep_bass.cpp`, proxy BassBoost tuning | Landed |
| F5 | Contour band fix, volume broadcast + poll, limiter profiles by makeup | Landed |
| F6 | Diagnostics screen, FGS re-attach | Landed |

**Gate:** complete [`DEVICE_QA.md`](DEVICE_QA.md) on hardware before claiming audible sign-off.

## Audio M1–M3 (post-F6)

| Track | Focus | Status |
|-------|--------|--------|
| M1 | AAudio sync fix, `measurement.io`, warmup, midband RMSE helper, Diagnostics | Landed |
| M2 | DP 2-band MBC + limiter; OEM attach fallback | Landed |
| M3 | `deep_bass_harmonic_params_json` + JNI; BassBoost mapping | Landed |

---

## Risks & mitigations

| Risk | Mitigation |
|------|------------|
| `DynamicsProcessing` missing or broken on OEM | Diagnostics; degrade message; optional in-app “DP not available” |
| Session 0 fought over by other EQ apps | Detect / notify; re-attach in FGS |
| UNPROCESSED not supported | Warn; allow measure with caveats or block install |
| Vendor DSP colors measurement | UI copy; suggest turning off sound effects in system settings |
| Chaquopy APK size / cold start | Lazy-init Python only for measure/fit/refit; unload after; APK size accepted for v1 |
| FGS idle CPU / memory | Event-driven FGS; no polls; scope volume/deep-bass work to toggles on |
| Dual-speaker + built-in mic | No channel balance; conservative stereo fit |
| Wrong single vs dual choice | Unresolved Auto blocks calibrate; toggle always visible; short UI copy before first sweep |

---

## Resume checklist (IDE)

1. Read **Current state** and **Current phase** at top of this file.
2. `docs/UPSTREAM.md` — note vendor commit when syncing DSP copies.
3. Build & run on device; fix compile blockers in Phase 0.
4. Implement phases in order; do not skip Phase 2 (bypass) before calling MVP “done.”
5. When adding Python entry points, extend `android_bridge.py` and mirror methods in `CalibrationBridge.kt`.

---

## Suggested MVP definition

**MVP = Phase 0 + 1 + 2** with **Mono + StereoLr** measure (user toggle whenever Auto cannot determine layout), one active profile, main switches wired except deep bass and volume loudness (can default off until Phase 4). StereoHybrid and reliable Auto heuristics can land in Phase 3.

---

## Agent / contributor notes

- Minimize diffs; match existing Kotlin style in `app/src/main/java`.
- Sync Python from vendor intentionally; record SHA in `docs/UPSTREAM.md`.
- Do not commit `local.properties`, keystores, or recorded sweep WAVs with PII.