"""Compare captured Kestrel bridge runs. Requires Pillow and NumPy. No phone access."""
import argparse
import hashlib
import json
from pathlib import Path

import numpy as np
from PIL import Image


def load(folder):
    result = json.loads((folder / "result.json").read_text(encoding="utf-8"))
    summary = json.loads((folder / "summary.json").read_text(encoding="utf-8"))
    image = folder / "render.png"
    if hashlib.sha256(image.read_bytes()).hexdigest() != summary["sha"]:
        raise ValueError(f"Wrong PNG in {folder}")
    if result["status"] != "complete" or not result["gpu"]["verified_vulkan"]:
        raise ValueError(f"Incomplete or non-Vulkan render in {folder}")
    if result["shadow_warning_lines"] or result["render_seconds"] != summary["secs"]:
        raise ValueError(f"Shadow warning or timing mismatch in {folder}")
    with Image.open(image) as png:
        pixels = np.array(png.convert("RGB"), dtype=np.int16)
    if pixels.shape != (1024, 1024, 3) or result["eevee_settings"]["taa_render_samples"] != 64:
        raise ValueError(f"Unexpected Kestrel resolution or sampling in {folder}")
    settings = {k: result[k] for k in ("blender_version", "design", "scene", "eevee_settings",
                                      "shadow_pool_size_mib", "world_probe_resolution")}
    return settings, pixels, summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reference", type=Path)
    parser.add_argument("runs", nargs="+", type=Path)
    args = parser.parse_args()
    reference, pixels, _ = load(args.reference)
    failed = False
    for folder in args.runs:
        settings, actual, summary = load(folder)
        if settings != reference:
            raise ValueError(f"Different scene or render settings in {folder}")
        delta = np.abs(actual - pixels)
        changed = float((delta.max(axis=2) > 8).mean())
        # Scene-specific regression tripwire, not a perceptual equivalence test.
        review = changed > 0.01
        failed |= review
        stats = {k: summary[k] for k in ("secs", "samples", "pss_max", "graphics_max",
                                         "gpu_start", "gpu_max", "bat_max", "thermal_max")}
        print(json.dumps(dict(run=folder.name, **stats, mean_error=float(delta.mean()),
                              max_error=int(delta.max()), fraction_over_8=changed, review=review)))
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(main())
