# Audio fidelity model (Android apply)

## What we optimize

Upstream Python fits a **minimum-phase biquad chain** (high-pass, peaking, shelves). That is the **designed** correction.

## What we play

Sideloaded apps apply correction on **session 0** via `DynamicsProcessing` **PreEQ**: up to 32 log-spaced bands, each a shelf described by **cutoff frequency + gain (dB)** only—no per-band Q.

The bridge samples the designed chain magnitude at band centers, clips to ±12 dB, and pushes those gains to PreEQ (`dp_preq_gains_json` / `calibration_dp_playback.py`).

**You hear the applied (DP) curve**, not the ideal biquad sum. Charts show both traces when available.

The **dashed** equalizer trace models **stacked lowshelves** at each PreEQ band cutoff (`dp_shelf_cascade_magnitude_db`), not log interpolation between band centers. Legacy interpolation (`dp_magnitude_on_grid`) remains for tests only.

## DP-aware fitting

New profiles default to `playback_model: dp32`: after the ideal fit, filter gains are refined so error is minimized against the **cascade** magnitude (`refine_filter_gains_for_dp`). After refine, `loudness_loss_db` and `net_input_gain_db` are updated from the applied curve so calibration off/on level match stays honest.

## Loudness

ISO-style contour is applied on **PostEQ** when enabled (calibration stays on PreEQ). Input gain carries makeup past the contour, matching upstream limiter placement intent.

## Deep bass

Upstream **bankstown** harmonic synthesis needs per-sample DSP. On Android we use a **BassBoost proxy** scaled from measurement knee and harmonic residual (`deep_bass_strength_json`). Native `deep_bass.cpp` holds a reference harmonic model for tuning, not the live path.

## Limits

- No root / no bypass of OEM DSP (Dolby, Dirac, etc.).
- Bluetooth and many USB routes may not receive session-0 effects; use Diagnostics.
- **Check calibration** compares the verification sweep to `predicted_response_applied_db` when `playback_model` is `dp32` (what PreEQ should do), not the ideal biquad sum. Sweeps may still miss session-0 effects on some routes; inconclusive copy covers that case.

## Measurement

Prefer **UNPROCESSED** mic when exposed. Calibration capture uses **AAudio** when [`measurement_io`](app/src/main/cpp/measurement_io.cpp) loads and `AAudio_isAAudioSupported()`; otherwise `AudioTrack` + `AudioRecord`. Music playback is unchanged.