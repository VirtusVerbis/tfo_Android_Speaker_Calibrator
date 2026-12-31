"""Thin Chaquopy entry points wrapping upstream calibration modules."""

from __future__ import annotations

import json
import math
from datetime import datetime, timezone
from pathlib import Path

LEVEL_PROBE_SPEC = dict(
    seconds=0.4, repeats=1, pre_silence=0.1, block_gap=0.05, response_tail=0.15
)
LEVEL_PROBE_LEAD_SECONDS = 0.8
LEVEL_PROBE_TAIL_SECONDS = 0.25
RECORD_LEAD_SECONDS = 1.0
LEVEL_SEARCH_ATTEMPTS = 4
LEVEL_SEARCH_START_OFFSET_DB = -12.0
LEVEL_SEARCH_BOUNDS_DB = (-24.0, 6.0)
DEFAULT_SWEEP_LEVEL_DBFS = -27.0
DEFAULT_HIGHPASS_HZ = 70.0


def bypass_level_match_json(fit_json: str) -> str:
    """Return bypass trim in dB for a serialized fit dict."""
    from calibration_levels import bypass_level_match_db

    fit = json.loads(fit_json) if fit_json else {}
    return json.dumps({"level_match_db": bypass_level_match_db(fit)})


def ping() -> str:
    """Verify numpy/scipy and module imports on device."""
    import calibration_levels  # noqa: F401
    import calibration_dsp  # noqa: F401
    import numpy  # noqa: F401
    import scipy  # noqa: F401

    return "ok"


def measurement_constants_json() -> str:
    return json.dumps(
        {
            "rate_hz": 48_000,
            "level_probe_lead_seconds": LEVEL_PROBE_LEAD_SECONDS,
            "level_probe_tail_seconds": LEVEL_PROBE_TAIL_SECONDS,
            "record_lead_seconds": RECORD_LEAD_SECONDS,
            "level_search_attempts": LEVEL_SEARCH_ATTEMPTS,
            "level_search_start_offset_db": LEVEL_SEARCH_START_OFFSET_DB,
            "level_search_bounds_db": list(LEVEL_SEARCH_BOUNDS_DB),
            "default_sweep_level_dbfs": DEFAULT_SWEEP_LEVEL_DBFS,
        }
    )


def _import_dsp():
    from calibration_dsp import SweepSpec, build_measurement_signal, make_sweep
    import numpy as np

    return SweepSpec, build_measurement_signal, make_sweep, np


def build_level_probe_program_json(level_dbfs: float, rate_hz: int = 48_000) -> str:
    SweepSpec, build_measurement_signal, _, np = _import_dsp()
    spec = SweepSpec(rate=rate_hz, level_dbfs=float(level_dbfs), **LEVEL_PROBE_SPEC)
    program, _schedule = build_measurement_signal(spec)
    lead = np.zeros(
        (int(round(LEVEL_PROBE_LEAD_SECONDS * rate_hz)), 2), dtype=np.float64
    )
    tail_frames = int(round(LEVEL_PROBE_TAIL_SECONDS * rate_hz))
    tail = np.zeros((tail_frames, 2), dtype=np.float64)
    stereo = np.vstack((lead, program, tail))
    pcm = _stereo_to_pcm16(stereo)
    return json.dumps(
        {
            "rate_hz": rate_hz,
            "duration_frames": int(stereo.shape[0]),
            "pcm16_base64": _b64(pcm),
        }
    )


def build_measurement_program_json(
    level_dbfs: float, layout: str, rate_hz: int = 48_000
) -> str:
    SweepSpec, build_measurement_signal, _, np = _import_dsp()
    spec = SweepSpec(rate=rate_hz, level_dbfs=float(level_dbfs))
    program, schedule = build_measurement_signal(spec)
    layout_key = (layout or "stereo_lr").lower().replace(" ", "_")
    if layout_key in ("mono", "single"):
        program, schedule = _mono_measurement_program(spec, np)
    return json.dumps(
        {
            "rate_hz": rate_hz,
            "level_dbfs": float(level_dbfs),
            "layout": layout_key,
            "schedule": schedule,
            "pcm16_base64": _b64(_stereo_to_pcm16(program)),
        }
    )


def _mono_measurement_program(spec, np):
    from calibration_dsp import make_sweep

    sweep = make_sweep(spec)
    pre = np.zeros(int(round(spec.pre_silence * spec.rate)), dtype=np.float64)
    gap = np.zeros(int(round(spec.block_gap * spec.rate)), dtype=np.float64)
    tail = np.zeros(int(round(spec.response_tail * spec.rate)), dtype=np.float64)
    chunks: list = [np.column_stack((pre, pre))]
    schedule: list[dict] = []
    cursor = pre.size
    for repeat in range(spec.repeats):
        active = np.zeros((sweep.size, 2), dtype=np.float64)
        active[:, 0] = sweep
        schedule.append(
            {"output_channel": 0, "repeat": repeat, "start_frame": cursor}
        )
        chunks.extend(
            (
                active,
                np.column_stack((tail, tail)),
                np.column_stack((gap, gap)),
            )
        )
        cursor += sweep.size + tail.size + gap.size
    return np.vstack(chunks), schedule


def analyse_level_probe_wav_json(wav_path: str, rate_hz: int) -> str:
    from calibration_dsp import analyse_level_probe, read_pcm16_wave_channels

    captures = read_pcm16_wave_channels(Path(wav_path), int(rate_hz))
    result = analyse_level_probe(captures, int(rate_hz))
    return json.dumps(result)


def plan_probe_step_json(
    level_dbfs: float,
    probe_json: str,
    bounds_json: str,
    trace_json: str,
) -> str:
    from calibration_dsp import LevelSearchPolicy, _peak_follows_level, plan_probe_level
    import numpy as np

    probe = json.loads(probe_json)
    low, high = json.loads(bounds_json)
    trace: list[dict] = json.loads(trace_json) if trace_json else []
    policy = LevelSearchPolicy()
    ceiling = float(high)
    level = float(np.clip(level_dbfs, low, ceiling))
    for entry in trace:
        if entry.get("clipped_samples", 0) > 0:
            ceiling = max(
                low,
                min(ceiling, float(entry["level_dbfs"]) - policy.clip_ceiling_margin_db),
            )
    plan = plan_probe_level(level, probe, (float(low), ceiling), policy, None)
    entry = {"level_dbfs": round(level, 2), **probe, "status": plan["status"]}
    if trace and not plan["done"] and not _peak_follows_level(trace[-1], entry, policy):
        plan = {
            "level_dbfs": min(level, float(trace[-1]["level_dbfs"])),
            "done": True,
            "status": "level-independent",
        }
        entry["status"] = plan["status"]
    next_level = float(np.clip(plan["level_dbfs"], low, ceiling))
    return json.dumps(
        {
            "done": bool(plan["done"]),
            "status": plan["status"],
            "next_level_dbfs": round(next_level, 2),
            "attempt": entry,
            "ceiling_dbfs": round(ceiling, 2),
        }
    )


def summarize_level_search_json(trace_json: str, bounds_json: str) -> str:
    from calibration_dsp import LevelSearchPolicy
    import numpy as np

    trace: list[dict] = json.loads(trace_json) if trace_json else []
    low, high = json.loads(bounds_json)
    policy = LevelSearchPolicy()
    if not trace:
        return json.dumps(
            {
                "selected_level_dbfs": DEFAULT_SWEEP_LEVEL_DBFS,
                "status": "unsettled",
                "confirmed": False,
                "attempts": [],
                "level_bounds_dbfs": [round(float(low), 2), round(float(high), 2)],
            }
        )
    last_status = trace[-1].get("status", "not-run")
    level = float(trace[-1]["level_dbfs"])
    if last_status not in ("converged",) and not str(last_status).startswith("limited-by"):
        clean = [
            item
            for item in trace
            if item.get("clipped_samples", 0) == 0
            and float(item.get("prominence_db", 0.0)) >= policy.minimum_prominence_db
        ]
        if clean:
            best = min(
                clean,
                key=lambda item: abs(
                    float(item["peak_dbfs"]) - policy.target_peak_dbfs
                ),
            )
            level = float(best["level_dbfs"])
            last_status = "best-tested"
    return json.dumps(
        {
            "target_peak_dbfs": policy.target_peak_dbfs,
            "level_bounds_dbfs": [round(float(low), 2), round(float(high), 2)],
            "selected_level_dbfs": round(level, 2),
            "status": last_status,
            "confirmed": last_status == "converged"
            or str(last_status).startswith("limited-by"),
            "attempts": trace,
        }
    )


def analyse_measurement_wav_json(
    wav_path: str,
    schedule_json: str,
    level_dbfs: float,
    rate_hz: int,
    layout: str = "stereo_lr",
) -> str:
    from calibration_dsp import SweepSpec, analyse_capture, read_pcm16_wave_channels

    schedule = json.loads(schedule_json)
    spec = SweepSpec(rate=int(rate_hz), level_dbfs=float(level_dbfs))
    captures = read_pcm16_wave_channels(Path(wav_path), int(rate_hz))
    channel = 0 if captures.shape[1] == 1 else _best_mic_channel(captures)
    measurement = analyse_capture(
        captures[:, channel],
        schedule,
        spec,
        record_lead_seconds=RECORD_LEAD_SECONDS,
        internal_mic=True,
        calibration=None,
    )
    measurement["layout"] = layout
    return json.dumps(measurement)


def fit_profile_json(
    measurement_json: str,
    voicing: str = "neutral",
    loudness: str = "protected",
    bass: str = "normal",
    layout: str = "stereo_lr",
    device_json: str | None = None,
) -> str:
    from calibration_optimizer import optimize_peq

    measurement = json.loads(measurement_json)
    quality = measurement.get("quality") or {}
    fit_payload = None
    if quality.get("accepted"):
        fit_payload = optimize_peq(
            measurement,
            voicing,
            internal_mic=True,
            loudness=loudness,
            bass=bass,
            channel_trim="off",
        )
    device = json.loads(device_json) if device_json else {}
    profile = {
        "schema_version": 5,
        "plugin_version": "tfs-android-0.1.0",
        "created_at": datetime.now(timezone.utc).isoformat(),
        "device": device,
        "speaker_layout": layout,
        "voicing": voicing,
        "loudness": loudness,
        "bass": bass,
        "channel_trim": "off",
        "safety": {
            "eq_max_db": fit_payload["maximum_allowed_boost_db"] if fit_payload else 0,
            "eq_min_db": fit_payload["cut_limit_db"] if fit_payload else 0,
            "highpass_hz": fit_payload["highpass_hz"] if fit_payload else DEFAULT_HIGHPASS_HZ,
            "highpass_stages": fit_payload["highpass_stages"] if fit_payload else 2,
            "limiter_ceiling_dbfs": -1,
        },
        "measurement": measurement,
        "quality": quality,
        "fit": fit_payload,
    }
    return json.dumps(profile)


def chart_series_json(profile_json: str) -> str:
    """Fill missing chart arrays on a profile (repair path for older saves)."""
    import numpy as np
    from calibration_optimizer import chain_response, perceptual_smooth

    root = json.loads(profile_json) if profile_json else {}
    measurement = root.get("measurement") or {}
    fit = root.get("fit")
    if not fit or not measurement:
        return json.dumps(root)
    frequencies = np.asarray(measurement.get("frequency_hz", []), dtype=float)
    if frequencies.size < 2:
        return json.dumps(root)
    rate = int(measurement.get("rate_hz", 48_000))
    level = np.asarray(measurement.get("level_dbfs", []), dtype=float)
    if "correction_response_db" not in fit:
        sections = _fit_chain_sections(fit)
        if sections:
            correction = 20.0 * np.log10(
                np.maximum(np.abs(chain_response(sections, frequencies, rate)), 1e-12)
            )
            fit["correction_response_db"] = np.round(correction, 3).tolist()
    if "predicted_response_db" not in fit and "correction_response_db" in fit:
        correction = np.asarray(fit["correction_response_db"], dtype=float)
        smooth = perceptual_smooth(frequencies, level) if level.size == frequencies.size else level
        fit["predicted_response_db"] = np.round(smooth + correction, 3).tolist()
    if "target" not in fit and "predicted_response_db" in fit:
        fit["target"] = {"aligned_db": fit["predicted_response_db"]}
    root["fit"] = fit
    return json.dumps(root)


def dp_preq_gains_json(fit_json: str, band_count: int = 32, rate_hz: int = 48_000) -> str:
    """Sample the fitted EQ chain at log-spaced band edges for DynamicsProcessing."""
    from calibration_optimizer import chain_response
    import numpy as np

    fit = json.loads(fit_json) if fit_json else {}
    if not fit:
        return json.dumps({"cutoff_hz": [], "gain_db": []})
    edges = np.asarray(_dp_band_edges(int(band_count)), dtype=float)
    frequencies = np.sqrt(edges[:-1] * edges[1:])
    sections = _fit_chain_sections(fit)
    if sections:
        response = 20.0 * np.log10(
            np.maximum(np.abs(chain_response(sections, frequencies, rate_hz)), 1e-12)
        )
    else:
        response = np.zeros_like(frequencies)
    gains = np.clip(response, -12.0, 12.0)
    return json.dumps(
        {
            "cutoff_hz": [round(float(f), 2) for f in edges[1:]],
            "gain_db": [round(float(g), 3) for g in gains],
        }
    )


def _fit_chain_sections(fit: dict) -> list[tuple[str, float, float, float]]:
    sections: list[tuple[str, float, float, float]] = []
    highpass = fit.get("highpass") or {}
    corner = float(highpass.get("frequency_hz", fit.get("highpass_hz", DEFAULT_HIGHPASS_HZ)))
    q = float(highpass.get("q", 0.707))
    stages = int(highpass.get("stages", fit.get("highpass_stages", 2)))
    for _ in range(max(1, min(2, stages))):
        sections.append(("highpass", corner, q, 0.0))
    for item in fit.get("filters") or []:
        kind = str(item.get("type", "peaking"))
        if kind == "lowshelf":
            kind = "lowshelf"
        elif kind == "highshelf":
            kind = "highshelf"
        else:
            kind = "peaking"
        sections.append(
            (
                kind,
                float(item["frequency_hz"]),
                float(item["q"]),
                float(item["gain_db"]),
            )
        )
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


def _dp_band_edges(band_count: int) -> list[float]:
    lows = [20.0 * (1000.0 / 20.0) ** (i / band_count) for i in range(band_count)]
    lows = [max(20.0, f) for f in lows]
    return lows + [20_000.0]


def _best_mic_channel(captures) -> int:
    import numpy as np

    rms = np.sqrt(np.mean(captures.astype(np.float64) ** 2, axis=0))
    return int(np.argmax(rms))


def _stereo_to_pcm16(stereo) -> bytes:
    import numpy as np

    clipped = np.clip(stereo, -0.999969, 0.999969)
    pcm = np.rint(clipped * 32767.0).astype("<i2")
    return pcm.tobytes()


def _b64(data: bytes) -> str:
    import base64

    return base64.standard_b64encode(data).decode("ascii")


LEVEL_VARIANT_FIELDS = (
    "bass_mode",
    "loudness_mode",
    "bass_shelf",
    "headroom_db",
    "boost_budget",
    "loudness_loss_db",
    "makeup_db",
    "net_input_gain_db",
    "input_gain_linear",
    "predicted_response_db",
    "correction_response_db",
    "weighted_rmse_after_db",
    "cross_validation_rmse_after_db",
)


def _profile_dict(profile_json: str) -> dict:
    return json.loads(profile_json) if profile_json else {}


def level_variants_for_profile(profile: dict) -> dict:
    import numpy as np
    from calibration_optimizer import (
        BASS_OPTIONS,
        LOUDNESS_OPTIONS,
        level_variant,
        _lowshelf_response_db,
    )

    fit = profile.get("fit") or {}
    if fit.get("variants"):
        return fit["variants"]
    measurement = profile.get("measurement") or {}
    frequencies = np.asarray(measurement.get("frequency_hz", []), dtype=float)
    if frequencies.size < 2:
        return {}
    measured_smooth = np.asarray(
        fit.get("measured_smoothed_db", measurement.get("level_dbfs", [])), dtype=float
    )
    correction = np.asarray(fit.get("correction_response_db", []), dtype=float)
    if correction.size != frequencies.size:
        return {}
    shelf = fit.get("bass_shelf") or fit.get("low_shelf")
    rate = int(measurement.get("rate_hz", 48_000))
    highpass = fit.get("highpass") or {}
    highpass_hz = float(highpass.get("frequency_hz", fit.get("highpass_hz", DEFAULT_HIGHPASS_HZ)))
    if shelf:
        correction = correction - _lowshelf_response_db(
            frequencies,
            shelf["frequency_hz"],
            shelf["q"],
            shelf["gain_db"],
            rate,
        )
    bass_cap = (fit.get("bass_protection") or {}).get("shelf_cap_db", 3.0)
    safe_floor = float(fit.get("safe_boost_floor_hz", highpass_hz))
    variants = {
        f"{bass_option}/{loudness_option}": level_variant(
            frequencies,
            measured_smooth,
            correction,
            safe_boost_floor=safe_floor,
            highpass_hz=highpass_hz,
            rate_hz=rate,
            bass=bass_option,
            loudness=loudness_option,
            bass_cap_db=float(bass_cap),
        )[0]
        for bass_option in BASS_OPTIONS
        for loudness_option in LOUDNESS_OPTIONS
    }
    fit["variants"] = variants
    profile["fit"] = fit
    return variants


def _variant_key(bass: str, loudness: str) -> str:
    return f"{(bass or 'normal').lower()}/{(loudness or 'protected').lower()}"


def effective_fit_json(profile_json: str, bass: str, loudness: str) -> str:
    profile = _profile_dict(profile_json)
    fit = dict(profile.get("fit") or {})
    if not fit:
        return json.dumps({})
    variants = level_variants_for_profile(profile)
    variant = variants.get(_variant_key(bass, loudness))
    if variant:
        for field in LEVEL_VARIANT_FIELDS:
            if field in variant:
                fit[field] = variant[field]
    merged = dict(fit)
    return json.dumps(merged)


def chart_series_for_variant_json(profile_json: str, bass: str, loudness: str) -> str:
    profile = _profile_dict(profile_json)
    level_variants_for_profile(profile)
    effective = json.loads(effective_fit_json(json.dumps(profile), bass, loudness))
    fit = dict(profile.get("fit") or {})
    for field in LEVEL_VARIANT_FIELDS:
        if field in effective:
            fit[field] = effective[field]
    profile["fit"] = fit
    return chart_series_json(json.dumps(profile))


def _equalizer_plot_frequencies(
    points: int = 160, min_hz: float = 40.0, max_hz: float = 20_000.0
):
    import numpy as np

    if points < 2:
        return np.asarray([min_hz, max_hz], dtype=float)
    ratio = max_hz / min_hz
    return min_hz * np.power(ratio, np.arange(points, dtype=float) / (points - 1))


def _eq_section_curve_db(
    shape: str,
    frequencies,
    center_hz: float,
    q: float,
    gain_db: float,
    rate: int,
):
    import numpy as np
    from calibration_optimizer import (
        _highpass_response_db,
        _section_response_db,
    )

    frequencies = np.asarray(frequencies, dtype=float)
    if shape == "highpass":
        return _highpass_response_db(frequencies, center_hz, q, rate)
    if shape in ("lowshelf", "highshelf", "peaking"):
        return _section_response_db(frequencies, shape, center_hz, q, gain_db, rate)
    return np.zeros_like(frequencies)


def _equalizer_sections_for_fit(fit: dict) -> list[dict]:
    sections: list[dict] = []
    if not fit:
        return sections
    highpass = fit.get("highpass") or {}
    corner = float(highpass.get("frequency_hz", fit.get("highpass_hz", DEFAULT_HIGHPASS_HZ)))
    stages = int(highpass.get("stages", fit.get("highpass_stages", 2)) or 2)
    q_hp = float(highpass.get("q", 0.707))
    for _ in range(max(1, min(2, stages))):
        sections.append(
            {
                "shape": "highpass",
                "frequency_hz": corner,
                "q": q_hp,
                "gain_db": 0.0,
                "label": "HP",
                "node": False,
            }
        )
    for index, item in enumerate(fit.get("filters") or []):
        kind = str(item.get("type", "peaking"))
        if kind not in ("peaking", "lowshelf", "highshelf"):
            kind = "peaking"
        sections.append(
            {
                "shape": kind,
                "frequency_hz": float(item["frequency_hz"]),
                "q": float(item["q"]),
                "gain_db": float(item["gain_db"]),
                "label": str(index + 1),
                "node": True,
            }
        )
    bass = fit.get("bass_shelf")
    if isinstance(bass, dict):
        sections.append(
            {
                "shape": "lowshelf",
                "frequency_hz": float(bass.get("frequency_hz", 120.0)),
                "q": float(bass.get("q", 0.707)),
                "gain_db": float(bass.get("gain_db", 0.0)),
                "label": "B",
                "node": True,
            }
        )
    return sections


def equalizer_chart_json(profile_json: str, bass: str, loudness: str) -> str:
    """Per-section EQ curves for the equalizer canvas (matches Panel.qml paintEqualizer)."""
    import numpy as np

    profile = _profile_dict(profile_json)
    measurement = profile.get("measurement") or {}
    rate = int(measurement.get("rate_hz", 48_000))
    effective = json.loads(effective_fit_json(profile_json, bass, loudness))
    if not effective:
        return json.dumps({"frequency_hz": [], "sections": [], "combined_db": [], "net_input_gain_db": 0.0})
    return _equalizer_chart_from_fit(effective, rate)


def _optimize_from_measurement(
    profile: dict, *, voicing: str, loudness: str, bass: str, channel_trim: str = "off"
):
    from calibration_optimizer import optimize_peq

    measurement = profile.get("measurement") or {}
    quality = measurement.get("quality") or {}
    if not quality.get("accepted"):
        raise ValueError("Measurement not accepted; cannot fit or refit.")
    return optimize_peq(
        measurement,
        voicing,
        internal_mic=True,
        loudness=loudness,
        bass=bass,
        channel_trim=channel_trim,
    )


def refit_profile_json(
    profile_json: str,
    voicing: str,
    bass: str | None = None,
    loudness: str | None = None,
) -> str:
    profile = _profile_dict(profile_json)
    measurement = profile.get("measurement")
    if not measurement:
        raise ValueError("No measurement in profile.")
    bass_key = bass or profile.get("bass", "normal")
    loudness_key = loudness or profile.get("loudness", "protected")
    fit_payload = _optimize_from_measurement(
        profile,
        voicing=voicing,
        loudness=loudness_key,
        bass=bass_key,
        channel_trim=profile.get("channel_trim", "off"),
    )
    profile["voicing"] = voicing
    profile["bass"] = bass_key
    profile["loudness"] = loudness_key
    profile["fit"] = fit_payload
    if profile.get("safety") and fit_payload:
        profile["safety"]["eq_max_db"] = fit_payload["maximum_allowed_boost_db"]
        profile["safety"]["eq_min_db"] = fit_payload["cut_limit_db"]
        profile["safety"]["highpass_hz"] = fit_payload["highpass_hz"]
        profile["safety"]["highpass_stages"] = fit_payload["highpass_stages"]
    return json.dumps(profile)


def preview_fit_curves_json(profile_json: str, voicing: str) -> str:
    profile = _profile_dict(profile_json)
    bass_key = profile.get("bass", "normal")
    loudness_key = profile.get("loudness", "protected")
    fit_payload = _optimize_from_measurement(
        profile,
        voicing=voicing,
        loudness=loudness_key,
        bass=bass_key,
        channel_trim=profile.get("channel_trim", "off"),
    )
    return json.dumps(
        {
            "correction_response_db": fit_payload.get("correction_response_db"),
            "predicted_response_db": fit_payload.get("predicted_response_db"),
        }
    )


def _equalizer_chart_from_fit(fit: dict, rate: int) -> str:
    import numpy as np

    frequencies = _equalizer_plot_frequencies()
    sections_meta = _equalizer_sections_for_fit(fit)
    combined = np.zeros_like(frequencies)
    sections_out = []
    for section in sections_meta:
        curve = _eq_section_curve_db(
            section["shape"],
            frequencies,
            section["frequency_hz"],
            section["q"],
            section["gain_db"],
            rate,
        )
        combined += curve
        sections_out.append({**section, "curve_db": np.round(curve, 3).tolist()})
    net = fit.get("net_input_gain_db")
    if net is None:
        net = -(float(fit.get("headroom_db", 1.0)))
    return json.dumps(
        {
            "frequency_hz": np.round(frequencies, 3).tolist(),
            "sections": sections_out,
            "combined_db": np.round(combined, 3).tolist(),
            "net_input_gain_db": round(float(net), 3),
            "rate_hz": rate,
        }
    )


def preview_equalizer_chart_json(profile_json: str, voicing: str) -> str:
    profile = _profile_dict(profile_json)
    measurement = profile.get("measurement") or {}
    rate = int(measurement.get("rate_hz", 48_000))
    bass_key = profile.get("bass", "normal")
    loudness_key = profile.get("loudness", "protected")
    fit_payload = _optimize_from_measurement(
        profile,
        voicing=voicing,
        loudness=loudness_key,
        bass=bass_key,
        channel_trim=profile.get("channel_trim", "off"),
    )
    return _equalizer_chart_from_fit(fit_payload, rate)


def loudness_apply_json(
    sink_volume_db: float,
    enabled: bool,
    input_gain_linear: float,
    bass_shelf_gain_db: float = 0.0,
    bass_taper_start_db: float = -3.0,
    bass_taper_floor: float = 0.0,
) -> str:
    """Numeric loudness + bass taper helpers for Android volume tracking."""
    from calibration_levels import loudness_makeup_db

    def loudness_level_db(volume_db: float) -> float:
        loudness_floor = -18.0
        extra_depth = 12.0
        extra = min(extra_depth, max(0.0, -volume_db))
        level = float(volume_db) - extra
        return max(loudness_floor, min(0.0, level))

    def loudness_makeup_linear(level_db: float) -> float:
        share = 0.85
        return 10.0 ** (-level_db * share / 20.0)

    level = loudness_level_db(sink_volume_db) if enabled else 0.0
    makeup = loudness_makeup_linear(level)
    limiter_gain = float(input_gain_linear) * makeup

    fraction = bass_taper_floor + (1.0 - bass_taper_floor) * min(
        1.0, max(0.0, float(sink_volume_db) / float(bass_taper_start_db))
    )
    effective_bass_gain = round(float(bass_shelf_gain_db) * fraction, 3)
    return json.dumps(
        {
            "loudcomp_volume_db": round(level, 3),
            "limiter_input_gain_linear": round(limiter_gain, 6),
            "bass_shelf_gain_db": effective_bass_gain,
            "sink_volume_db": round(float(sink_volume_db), 3),
        }
    )


def media_volume_to_db_json(volume_index: int, max_index: int) -> str:
    if max_index <= 0:
        db = 0.0
    else:
        db = -48.0 * (1.0 - float(volume_index) / float(max_index))
    return json.dumps({"volume_db": round(db, 2)})