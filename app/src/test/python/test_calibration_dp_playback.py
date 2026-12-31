"""Device/venv with scipy: PYTHONPATH=app/src/main/python python -m unittest discover -s app/src/test/python"""
from __future__ import annotations

import json
import sys
import unittest
from pathlib import Path

PY = Path(__file__).resolve().parents[2] / "main" / "python"
if str(PY) not in sys.path:
    sys.path.insert(0, str(PY))

try:
    import scipy  # noqa: F401
except ImportError:
    scipy = None


@unittest.skipUnless(scipy is not None, "scipy required (run on device or Chaquopy venv)")
class DpPlaybackTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        from calibration_dp_playback import (  # noqa: WPS433
            dp_applied_curve_for_sections,
            dp_band_centers,
            dp_magnitude_on_grid,
            dp_raster_gains_db,
            dp_shelf_cascade_magnitude_db,
        )

        cls.dp_applied_curve_for_sections = dp_applied_curve_for_sections
        cls.dp_band_centers = dp_band_centers
        cls.dp_magnitude_on_grid = dp_magnitude_on_grid
        cls.dp_raster_gains_db = dp_raster_gains_db
        cls.dp_shelf_cascade_magnitude_db = dp_shelf_cascade_magnitude_db

    def test_raster_has_32_bands(self):
        cutoffs, gains = self.dp_raster_gains_db([], band_count=32, rate_hz=48_000)
        self.assertEqual(len(cutoffs), 32)
        self.assertEqual(len(gains), 32)

    def test_cascade_flat_when_gains_zero(self):
        from calibration_dp_playback import dp_band_edges

        edges = dp_band_edges(32)
        cutoffs = edges[1:]
        freqs = self.dp_band_centers(8)
        curve = self.dp_shelf_cascade_magnitude_db(
            cutoffs, [0.0] * 32, freqs, 48_000
        )
        self.assertTrue(all(abs(v) < 0.05 for v in curve))

    def test_cascade_differs_from_log_interp_on_peaking_chain(self):
        freqs = self.dp_band_centers(32)
        sections = [
            ("highpass", 120.0, 0.707, 0.0),
            ("peaking", 800.0, 2.0, -4.0),
            ("peaking", 3500.0, 1.5, 3.0),
        ]
        interp = self.dp_magnitude_on_grid(sections, freqs, 48_000)
        cascade = self.dp_applied_curve_for_sections(sections, freqs, 48_000)
        delta = float(abs(interp - cascade).max())
        self.assertGreater(delta, 0.5)

    def test_loudness_contour_emits_32_bands(self):
        from android_bridge import loudness_contour_band_db_json  # noqa: WPS433

        payload = json.loads(loudness_contour_band_db_json(-12.0, 32))
        self.assertEqual(len(payload["gain_db"]), 32)


if __name__ == "__main__":
    unittest.main()