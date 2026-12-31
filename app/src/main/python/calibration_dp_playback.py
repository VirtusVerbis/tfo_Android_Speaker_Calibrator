"""Simulate DynamicsProcessing PreEQ rasterization (session-0 apply path)."""

from __future__ import annotations

import math

import numpy as np

from calibration_optimizer import chain_response, perceptual_smooth

DP_GAIN_CLIP_DB = 12.0
DEFAULT_BAND_COUNT = 32
DEFAULT_HIGHPASS_HZ = 55.0


def dp_band_edges(band_count: int) -> np.ndarray:
    lows = [20.0 * (1000.0 / 20.0) ** (i / band_count) for i in range(band_count)]
    lows = [max(20.0, f) for f in lows]
    return np.asarray(lows + [20_000.0], dtype=float)


def dp_band_centers(band_count: int) -> np.ndarray:
    edges = dp_band_edges(band_count)
    return np.sqrt(edges[:-1] * edges[1:])


def dp_raster_gains_db(
    sections,
    band_count: int = DEFAULT_BAND_COUNT,
    rate_hz: int = 48_000,
    *,
    clip_db: float = DP_GAIN_CLIP_DB,
) -> tuple[np.ndarray, np.ndarray]:
    """Magnitude sampled like [dp_preq_gains_json] (centers, clip, shelf cutoffs)."""
    edges = dp_band_edges(band_count)
    frequencies = dp_band_centers(band_count)
    if sections:
        response = 20.0 * np.log10(
            np.maximum(np.abs(chain_response(sections, frequencies, rate_hz)), 1e-12)
        )
    else:
        response = np.zeros_like(frequencies)
    gains = np.clip(response, -clip_db, clip_db)
    return edges[1:].copy(), gains


def dp_magnitude_on_grid(
    sections,
    frequencies: np.ndarray,
    rate_hz: int,
    band_count: int = DEFAULT_BAND_COUNT,
    *,
    clip_db: float = DP_GAIN_CLIP_DB,
) -> np.ndarray:
    """Interpolate rasterized DP shelf gains (legacy chart / debug only)."""
    frequencies = np.asarray(frequencies, dtype=float)
    _, gains = dp_raster_gains_db(sections, band_count, rate_hz, clip_db=clip_db)
    centers = dp_band_centers(band_count)
    return np.interp(
        np.log(frequencies),
        np.log(centers),
        gains,
        left=float(gains[0]),
        right=float(gains[-1]),
    )


def dp_shelf_cascade_magnitude_db(
    cutoffs_hz: np.ndarray,
    gains_db: np.ndarray,
    frequencies: np.ndarray,
    rate_hz: int,
    *,
    shelf_q: float = 0.707,
) -> np.ndarray:
    """Magnitude of stacked DP PreEQ shelves (cutoff + gain per band).

    Android ``DynamicsProcessing.EqBand`` at each band edge behaves like a
    lowshelf pivot; we multiply complex magnitudes in the linear domain.
    """
    from calibration_optimizer import _lowshelf_response_db

    frequencies = np.asarray(frequencies, dtype=float)
    cutoffs_hz = np.asarray(cutoffs_hz, dtype=float)
    gains_db = np.asarray(gains_db, dtype=float)
    linear = np.ones_like(frequencies, dtype=float)
    for cutoff, gain in zip(cutoffs_hz, gains_db):
        if abs(float(gain)) < 1e-6:
            continue
        shelf_db = _lowshelf_response_db(
            frequencies, float(cutoff), shelf_q, float(gain), int(rate_hz)
        )
        linear *= 10.0 ** (shelf_db / 20.0)
    return 20.0 * np.log10(np.maximum(linear, 1e-12))


def dp_applied_curve_for_sections(
    sections,
    frequencies: np.ndarray,
    rate_hz: int,
    band_count: int = DEFAULT_BAND_COUNT,
    *,
    clip_db: float = DP_GAIN_CLIP_DB,
) -> np.ndarray:
    cutoffs, gains = dp_raster_gains_db(
        sections, band_count, int(rate_hz), clip_db=clip_db
    )
    return dp_shelf_cascade_magnitude_db(cutoffs, gains, frequencies, rate_hz)


def dp_applied_curve_for_fit(
    fit: dict,
    frequencies: np.ndarray,
    rate_hz: int,
    band_count: int = DEFAULT_BAND_COUNT,
    *,
    clip_db: float = DP_GAIN_CLIP_DB,
) -> np.ndarray:
    """Applied correction (dB) for chart + refine — matches session-0 PreEQ path."""
    return dp_applied_curve_for_sections(
        fit_chain_sections(fit),
        frequencies,
        rate_hz,
        band_count,
        clip_db=clip_db,
    )


def fit_chain_sections(fit: dict, filter_gains: np.ndarray | None = None) -> list[tuple[str, float, float, float]]:
    sections: list[tuple[str, float, float, float]] = []
    highpass = fit.get("highpass") or {}
    corner = float(highpass.get("frequency_hz", fit.get("highpass_hz", DEFAULT_HIGHPASS_HZ)))
    q = float(highpass.get("q", 0.707))
    stages = int(highpass.get("stages", fit.get("highpass_stages", 2)))
    for _ in range(max(1, min(2, stages))):
        sections.append(("highpass", corner, q, 0.0))
    filters = fit.get("filters") or []
    for index, item in enumerate(filters):
        kind = str(item.get("type", "peaking"))
        gain = float(filter_gains[index]) if filter_gains is not None else float(item["gain_db"])
        sections.append((kind, float(item["frequency_hz"]), float(item["q"]), gain))
    bass = fit.get("bass_shelf")
    if isinstance(bass, dict):
        sections.append(
            (
                "lowshelf",
                float(bass.get("frequency_hz", 120.0)),
                float(bass.get("q", 0.707)),
                float(bass.get("gain_db", 0.0)),
            )
        )
    return sections


def refresh_fit_applied_curves(
    fit: dict,
    measurement: dict,
    band_count: int = DEFAULT_BAND_COUNT,
) -> dict:
    frequencies = np.asarray(measurement["frequency_hz"], dtype=float)
    measured = np.asarray(measurement["level_dbfs"], dtype=float)
    rate = int(measurement.get("rate_hz", 48_000))
    measured_smooth = perceptual_smooth(frequencies, measured)
    applied = dp_applied_curve_for_fit(fit, frequencies, rate, band_count)
    fit["correction_response_applied_db"] = np.round(applied, 3).tolist()
    fit["predicted_response_applied_db"] = np.round(measured_smooth + applied, 3).tolist()
    sync_loudness_metadata_for_applied(fit, frequencies, measured_smooth)
    return fit


def sync_loudness_metadata_for_applied(
    fit: dict,
    frequencies: np.ndarray,
    measured_smooth: np.ndarray,
) -> None:
    """Reconcile loudness loss / makeup using the DP-applied correction (A/B honesty)."""
    from calibration_levels import loudness_makeup_db
    from calibration_optimizer import pink_loudness_db

    applied = np.asarray(fit.get("correction_response_applied_db", []), dtype=float)
    if applied.size != frequencies.size:
        return
    loudness_mode = str(fit.get("loudness_mode", "protected"))
    headroom_db = float(fit.get("headroom_db", 1.0))
    before = pink_loudness_db(frequencies, measured_smooth)
    after = pink_loudness_db(frequencies, measured_smooth + applied)
    loudness_loss_db = max(0.0, before - after)
    makeup_db = loudness_makeup_db(loudness_loss_db, loudness_mode)
    net_input_gain_db = makeup_db - headroom_db
    fit["loudness_loss_applied_db"] = round(loudness_loss_db, 2)
    fit["loudness_loss_db"] = round(loudness_loss_db, 2)
    fit["makeup_db"] = makeup_db
    fit["net_input_gain_db"] = round(net_input_gain_db, 2)
    fit["input_gain_linear"] = round(10.0 ** (net_input_gain_db / 20.0), 6)


def refine_filter_gains_for_dp(
    fit: dict,
    measurement: dict,
    band_count: int = DEFAULT_BAND_COUNT,
) -> dict:
    """Nudge filter gains so DP-raster error vs target decreases."""
    from scipy.optimize import minimize

    frequencies = np.asarray(measurement["frequency_hz"], dtype=float)
    measured = np.asarray(measurement["level_dbfs"], dtype=float)
    rate = int(measurement.get("rate_hz", 48_000))
    measured_smooth = perceptual_smooth(frequencies, measured)
    target = np.asarray(fit["target"]["aligned_db"], dtype=float)
    filters = list(fit.get("filters") or [])
    if not filters:
        return refresh_fit_applied_curves(fit, measurement, band_count)

    x0 = np.asarray([float(f["gain_db"]) for f in filters], dtype=float)
    valid = (frequencies >= 160.0) & (frequencies <= 10_000.0)

    def objective(gains: np.ndarray) -> float:
        sections = fit_chain_sections(fit, filter_gains=gains)
        dp_corr = dp_applied_curve_for_sections(
            sections, frequencies, rate, band_count
        )
        residual = measured_smooth[valid] + dp_corr[valid] - target[valid]
        return float(np.mean(residual * residual))

    bounds = [(-15.0, 6.0) for _ in filters]
    result = minimize(objective, x0, method="L-BFGS-B", bounds=bounds)
    if result.success or not np.allclose(result.x, x0, atol=0.05):
        for item, g in zip(filters, result.x):
            item["gain_db"] = round(float(g), 3)
        fit["filters"] = filters
        fit["gains_db"] = [item["gain_db"] for item in filters]
    fit["playback_model"] = "dp32"
    return refresh_fit_applied_curves(fit, measurement, band_count)