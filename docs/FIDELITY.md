# Audio fidelity model (Android apply)

## What we optimize

Upstream Python fits a **minimum-phase biquad chain** (high-pass, peaking, shelves). That is the **designed** correction.

## What we play

Sideloaded apps apply correction on **session 0** via `DynamicsProcessing` **PreEQ**: up to 32 log-spaced bands, each a shelf described by **cutoff frequency + gain (dB)** only—no per-band Q.

The bridge samples the designed chain magnitude at band centers, clips to ±12 dB, and pushes those gains to PreEQ (`dp_preq_gains_json` / `calibration_dp_playback.py`).

**You hear the applied (DP) curve**, not the ideal biquad sum. Charts show both traces when available.

## DP-aware fitting

New profiles default to `playback_model: dp32`: after the ideal fit, filter gains are refined so error is minimized against **DP-rasterized** magnitude (`refine_filter_gains_for_dp`).

## Loudness

ISO-style contour is applied on **PostEQ** when enabled (calibration stays on PreEQ). Input gain carries makeup past the contour, matching upstream limiter placement intent.

## Deep bass

Upstream **bankstown** harmonic synthesis needs per-sample DSP. On Android we use a **BassBoost proxy** scaled from measurement knee and harmonic residual (`deep_bass_strength_json`). Native `deep_bass.cpp` holds a reference harmonic model for tuning, not the live path.

## Limits

- No root / no bypass of OEM DSP (Dolby, Dirac, etc.).
- Bluetooth and many USB routes may not receive session-0 effects; use Diagnostics.
- Check sweeps may not measure through the same graph as music playback; treat inconclusive/fail copy accordingly.

## Measurement

Prefer **UNPROCESSED** mic when exposed. **AAudio** is used when the native library loads; otherwise `AudioTrack` + `AudioRecord`.