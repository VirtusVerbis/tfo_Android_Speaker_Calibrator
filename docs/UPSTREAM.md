# Upstream reference

- Repository: https://github.com/thefreshoffice/omarchy-speaker-calibrator
- Vendored copy: `vendor/omarchy-speaker-calibrator` (git submodule-style clone; not a fork workflow requirement)
- Python modules shipped in the app: `app/src/main/python/` (sync from vendor on upgrades)

When updating upstream, copy these files and re-run Python tests from the vendor tree if desired:

- `calibration_dsp.py`
- `calibration_optimizer.py`
- `calibration_levels.py`
- `calibration_io.py`
- `calibration_share.py`

Record the upstream tag or commit SHA here after each sync:

- **Initial import:** `main` @ `d4b4aa95a4bf2f2aace38df0aeb70361fa043675` (2026-12-29)