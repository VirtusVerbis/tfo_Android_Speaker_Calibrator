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
    """Interpolate rasterized DP shelves onto an arbitrary log-spaced grid."""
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
    sections = fit_chain_sections(fit)
    applied = dp_magnitude_on_grid(sections, frequencies, rate, band_count)
    fit["correction_response_applied_db"] = np.round(applied, 3).tolist()
    fit["predicted_response_applied_db"] = np.round(measured_smooth + applied, 3).tolist()
    return fit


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
        dp_corr = dp_magnitude_on_grid(sections, frequencies, rate, band_count)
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