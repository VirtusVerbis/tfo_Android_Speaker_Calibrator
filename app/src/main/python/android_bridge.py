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