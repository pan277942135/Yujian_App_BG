#!/usr/bin/env python3
"""Analyze the frozen Global Water V2.1 master and emit V2_MASTER_REGION_ANALYSIS.json.

Measures visual regions A-E defined by the frozen manifest normalized coordinates.
All numbers are derived from the real master PNG bytes; no hand-authored values.
"""
import json
import math
import sys
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
MASTER = ROOT / "app/src/main/assets/global_water_v1/master/global_water_background_v2_1_master.png"
OUT = ROOT / "docs/scene3d/V2_MASTER_REGION_ANALYSIS.json"
EXPECTED_SHA = "96fc73374a5cb0f4a704631e381d6bc1e4f443c4d4257b67c46c4f0083f53bea"

# Region boxes in normalized [0..1] coords, anchored on frozen manifest identity facts.
# A: top surface optics band (manifest surface_ripples_y_range 0..0.11)
# B: upper-right primary light source + ingress cone (manifest sunlight_origin 0.94,0.04)
# C: central clean water corridor (manifest center_quiet_corridor x .2-.8 y .24-.72)
# D: bottom caustic floor band (manifest caustics_y_range .64..1.0)
# E: left/right bubble + particle spawn corridors (manifest bubble spawn x ranges)
REGIONS = {
    "A_TOP_SURFACE_OPTICS": (0.00, 0.00, 1.00, 0.14),
    "B_UPPER_RIGHT_SUNLIGHT": (0.58, 0.00, 1.00, 0.34),
    "C_CENTER_QUIET_WATER": (0.20, 0.24, 0.80, 0.72),
    "D_BOTTOM_CAUSTIC_FLOOR": (0.00, 0.64, 1.00, 1.00),
    "E_LEFT_BUBBLE_CORRIDOR": (0.04, 0.30, 0.20, 1.00),
    "F_RIGHT_BUBBLE_CORRIDOR": (0.80, 0.30, 0.96, 1.00),
}

ROLE = {
    "A_TOP_SURFACE_OPTICS": "Continuous water-air interface cues; must map to 3D surface plane in upper frustum.",
    "B_UPPER_RIGHT_SUNLIGHT": "Primary directional light origin; drives unified light vector and volumetric ingress.",
    "C_CENTER_QUIET_WATER": "Business-safe central corridor; keep low contrast, low texture, no large light occluders.",
    "D_BOTTOM_CAUSTIC_FLOOR": "Caustic receiving floor; world-space anchored, perspective near-large far-small.",
    "E_LEFT_BUBBLE_CORRIDOR": "Left particle/bubble spawn corridor; preserve edge distribution bias.",
    "F_RIGHT_BUBBLE_CORRIDOR": "Right particle/bubble spawn corridor; preserve edge distribution bias.",
}


def sha256(path: Path) -> str:
    import hashlib
    return hashlib.sha256(path.read_bytes()).hexdigest()


def srgb_to_linear(c):
    c = c / 255.0
    return np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)


def analyze(arr, box, W, H):
    x0, y0, x1, y1 = box
    px0, py0 = int(x0 * W), int(y0 * H)
    px1, py1 = int(x1 * W), int(y1 * H)
    sub = arr[py0:py1, px0:px1].astype(np.float64)
    lin = srgb_to_linear(sub)
    lum = 0.2126 * lin[:, :, 0] + 0.7152 * lin[:, :, 1] + 0.0722 * lin[:, :, 2]
    mean_rgb = sub.mean(axis=(0, 1))
    # contrast = std of linear luminance
    contrast = float(lum.std())
    mean_lum = float(lum.mean())
    # texture frequency: mean |gradient| of luminance (Sobel-like central difference)
    gy, gx = np.gradient(lum)
    grad = np.sqrt(gx * gx + gy * gy)
    tex = float(grad.mean())
    hi_freq_ratio = float((grad > (grad.mean() + grad.std())).mean())
    return {
        "box_normalized": [x0, y0, x1, y1],
        "pixel_span": [px0, py0, px1, py1],
        "area_ratio_of_frame": round(((x1 - x0) * (y1 - y0)), 5),
        "mean_srgb_rgb": [round(float(v), 1) for v in mean_rgb],
        "mean_hex_srgb": "#%02X%02X%02X" % tuple(int(round(v)) for v in mean_rgb),
        "mean_linear_luminance": round(mean_lum, 5),
        "contrast_linear_luma_std": round(contrast, 5),
        "texture_frequency_mean_gradient": round(tex, 5),
        "high_frequency_pixel_ratio": round(hi_freq_ratio, 5),
    }


def main():
    digest = sha256(MASTER)
    if digest != EXPECTED_SHA:
        print("MASTER SHA MISMATCH", digest, file=sys.stderr)
        sys.exit(2)
    im = Image.open(MASTER).convert("RGB")
    W, H = im.size
    arr = np.asarray(im)
    regions = {}
    for name, box in REGIONS.items():
        m = analyze(arr, box, W, H)
        m["visual_role"] = ROLE[name]
        regions[name] = m
    doc = {
        "document": "V2_MASTER_REGION_ANALYSIS",
        "purpose": "Quantified frozen-master region identity used to anchor the V2.0 3D camera composition.",
        "master_asset": {
            "path": "global_water_v1/master/global_water_background_v2_1_master.png",
            "width_px": W,
            "height_px": H,
            "bytes": MASTER.stat().st_size,
            "sha256": digest,
            "color_space": "sRGB (no embedded ICC; decoded to linear for luminance math)",
        },
        "measurement_method": {
            "rgb": "arithmetic mean of 8-bit sRGB channels over region box",
            "luminance": "Rec.709 linear luminance via sRGB->linear transfer",
            "contrast": "standard deviation of linear luminance",
            "texture_frequency": "mean magnitude of luminance gradient (central difference)",
            "high_frequency_ratio": "fraction of pixels with gradient > mean + 1 std",
            "threshold_policy": "REGIONS AND BOXES ARE FROZEN FROM V1 MANIFEST; values are measured once and must not be re-tuned to force a gate.",
        },
        "regions": regions,
        "camera_composition_constraints": {
            "surface_plane": "Map region A to upper frustum water surface plane; do not enlarge beyond ~14% screen height.",
            "primary_light_direction_source": "Region B centroid + manifest sunlight_origin (0.94,0.04); unified light vector.",
            "center_safe_corridor": "Region C must remain low-texture and unobstructed; target contrast <= measured baseline * 1.25.",
            "caustic_floor": "Region D must be world-space anchored, near-large/far-small; do not paste as screen overlay.",
        },
        "source_attribution": "Derived measurement of frozen master from pan277942135/Yujian_App_Aistudio @ 88ee37aa (Project Internal).",
    }
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(doc, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print("wrote", OUT.relative_to(ROOT), "sha", digest[:12])
    for k, v in regions.items():
        print(f"  {k:26s} hex={v['mean_hex_srgb']} lum={v['mean_linear_luminance']:.4f} contrast={v['contrast_linear_luma_std']:.4f} tex={v['texture_frequency_mean_gradient']:.4f}")


if __name__ == "__main__":
    main()
