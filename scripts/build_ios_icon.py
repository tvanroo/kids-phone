#!/usr/bin/env python3
"""Render the Family Phone 1024x1024 opaque RGB AppIcon and Asset Catalog metadata.

Uses Pillow (with 2x supersampling) when available and falls back to a zero-dependency
pure-Python analytical SDF PNG encoder so it runs in any Python 3 environment.
Apple rejects App Store icons with an alpha channel, so output is strictly RGB (color type 2).
"""
from __future__ import annotations

import argparse
import json
import math
import struct
import zlib
from pathlib import Path

SIZE = 1024
# Brand deep teal palette (#004541 primary)
TEAL_LIGHT = (14, 108, 101)   # subtle top-left highlight
TEAL_BASE = (0, 69, 65)       # #004541
TEAL_DEEP = (0, 38, 36)       # subtle bottom-right depth
GLOW_RGB = (28, 132, 122)     # soft radial halo behind emblem
WHITE = (255, 255, 255)


def _clamp01(x: float) -> float:
    return 0.0 if x < 0.0 else (1.0 if x > 1.0 else x)


def _smoothstep(edge0: float, edge1: float, x: float) -> float:
    t = _clamp01((x - edge0) / (edge1 - edge0))
    return t * t * (3.0 - 2.0 * t)


def _lerp_rgb(a: tuple[float, float, float], b: tuple[float, float, float], t: float) -> tuple[float, float, float]:
    return (
        a[0] + (b[0] - a[0]) * t,
        a[1] + (b[1] - a[1]) * t,
        a[2] + (b[2] - a[2]) * t,
    )


def _sd_rounded_box(px: float, py: float, cx: float, cy: float, hx: float, hy: float, r: float) -> float:
    dx = abs(px - cx) - (hx - r)
    dy = abs(py - cy) - (hy - r)
    ox = dx if dx > 0.0 else 0.0
    oy = dy if dy > 0.0 else 0.0
    inside = min(max(dx, dy), 0.0)
    return math.hypot(ox, oy) + inside - r


def _sd_segment(px: float, py: float, ax: float, ay: float, bx: float, by: float) -> float:
    pax, pay = px - ax, py - ay
    bax, bay = bx - ax, by - ay
    denom = bax * bax + bay * bay
    h = _clamp01((pax * bax + pay * bay) / denom) if denom > 0.0 else 0.0
    return math.hypot(pax - bax * h, pay - bay * h)


def _sd_shield(px: float, py: float, cx: float, cy: float, scale: float) -> float:
    """Symmetric heraldic shield SDF centered near (cx, cy)."""
    # Normalize to shield space: x in [-1, 1], y in [-1, 1.15] (downward positive)
    x = abs(px - cx) / scale
    y = (py - cy) / scale
    # Top arch edges sloping slightly down from center
    # Approximate with upper rounded body + curved lower taper
    if y < -0.10:
        # Upper portion: flat-arched top + vertical-ish sides
        top_y = -0.92 + 0.14 * (x ** 1.6)
        side_x = 0.82
        d_top = top_y - y
        d_side = x - side_x
        if d_top > 0.0 and d_side > 0.0:
            return math.hypot(d_top, d_side) * scale
        return max(d_top, d_side) * scale
    # Lower curved taper from (0.82, -0.10) to (0.0, 1.05)
    t = _clamp01((y + 0.10) / 1.15)
    half_w = 0.82 * ((1.0 - t) ** 0.72)
    # Approximate signed distance with slight correction for slope
    d_edge = (x - half_w) * 0.82
    d_bottom = y - 1.05
    if d_edge > 0.0 and d_bottom > 0.0:
        return math.hypot(d_edge, d_bottom) * scale
    return max(d_edge, d_bottom) * scale


def _background_color(nx: float, ny: float) -> tuple[float, float, float]:
    """Smooth diagonal teal gradient with gentle center glow."""
    diag = _clamp01(0.55 * nx + 0.45 * ny)
    if diag < 0.52:
        col = _lerp_rgb(TEAL_LIGHT, TEAL_BASE, diag / 0.52)
    else:
        col = _lerp_rgb(TEAL_BASE, TEAL_DEEP, (diag - 0.52) / 0.48)
    dist = math.hypot(nx - 0.5, ny - 0.44)
    glow = max(0.0, 1.0 - dist / 0.58)
    glow = glow * glow * 0.24
    return _lerp_rgb(col, GLOW_RGB, glow)


def _render_with_pillow(size: int) -> bytes:
    """Render using Pillow with 4x supersampling for ultra-crisp anti-aliased edges."""
    from PIL import Image, ImageDraw

    ss = 4
    w = size * ss

    # 1. Base teal gradient + radial glow rendered cleanly at 256 then bicubic-scaled
    grad_sz = 256
    grad = Image.new("RGB", (grad_sz, grad_sz))
    pixels = grad.load()
    for y in range(grad_sz):
        ny = y / (grad_sz - 1)
        for x in range(grad_sz):
            nx = x / (grad_sz - 1)
            r, g, b = _background_color(nx, ny)
            pixels[x, y] = (int(round(r)), int(round(g)), int(round(b)))
    base = grad.resize((w, w), Image.Resampling.BICUBIC).convert("RGBA")

    # 2. Subtle drop shadow under the phone silhouette
    shadow_layer = Image.new("RGBA", (w, w), (0, 0, 0, 0))
    sd = ImageDraw.Draw(shadow_layer)
    cx, cy = w * 0.5, w * 0.5
    phone_hx, phone_hy = w * 0.205, w * 0.305
    phone_r = w * 0.056
    shadow_off = w * 0.016
    sd.rounded_rectangle(
        [cx - phone_hx, cy - phone_hy + shadow_off, cx + phone_hx, cy + phone_hy + shadow_off],
        radius=phone_r,
        fill=(0, 20, 18, 85),
    )
    try:
        from PIL import ImageFilter

        shadow_layer = shadow_layer.filter(ImageFilter.GaussianBlur(radius=w * 0.022))
    except ImportError:
        pass
    base = Image.alpha_composite(base, shadow_layer)

    # 3. Crisp white minimal phone body
    fg = Image.new("RGBA", (w, w), (0, 0, 0, 0))
    draw = ImageDraw.Draw(fg)
    draw.rounded_rectangle(
        [cx - phone_hx, cy - phone_hy, cx + phone_hx, cy + phone_hy],
        radius=phone_r,
        fill=(255, 255, 255, 255),
    )

    # 4. Inner deep-teal screen cutout
    bezel = w * 0.026
    screen_top = cy - phone_hy + w * 0.050
    screen_bot = cy + phone_hy - w * 0.044
    screen_left = cx - phone_hx + bezel
    screen_right = cx + phone_hx - bezel
    screen_r = w * 0.032
    draw.rounded_rectangle(
        [screen_left, screen_top, screen_right, screen_bot],
        radius=screen_r,
        fill=(0, 69, 65, 255),
    )

    # 5. Subtle screen top-to-bottom sheen
    screen_h = max(1, int(screen_bot - screen_top))
    sheen = Image.new("RGBA", (w, w), (0, 0, 0, 0))
    sh_draw = ImageDraw.Draw(sheen)
    for row in range(0, screen_h, max(1, ss)):
        t = row / screen_h
        alpha = int(round(36 * (1.0 - t)))
        if alpha > 0:
            yy = screen_top + row
            sh_draw.line([(screen_left, yy), (screen_right, yy)], fill=(110, 215, 200, alpha), width=ss)
    mask = Image.new("L", (w, w), 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        [screen_left, screen_top, screen_right, screen_bot],
        radius=screen_r,
        fill=255,
    )
    fg = Image.composite(Image.alpha_composite(fg, sheen), fg, mask)
    draw = ImageDraw.Draw(fg)

    # 6. Top speaker pill & bottom home indicator pill (teal inside white frame)
    spk_hw = w * 0.044
    spk_hh = w * 0.0075
    spk_cy = cy - phone_hy + w * 0.026
    draw.rounded_rectangle(
        [cx - spk_hw, spk_cy - spk_hh, cx + spk_hw, spk_cy + spk_hh],
        radius=spk_hh,
        fill=(0, 69, 65, 255),
    )
    ind_hw = w * 0.056
    ind_hh = w * 0.0075
    ind_cy = cy + phone_hy - w * 0.022
    draw.rounded_rectangle(
        [cx - ind_hw, ind_cy - ind_hh, cx + ind_hw, ind_cy + ind_hh],
        radius=ind_hh,
        fill=(0, 69, 65, 255),
    )

    # 7. Centered white shield emblem inside the phone screen
    shield_cy = (screen_top + screen_bot) * 0.5 + w * 0.002
    shield_s = w * 0.105
    pts: list[tuple[float, float]] = []
    # Build smooth closed shield polygon
    # Top arch from left (-0.82) to right (+0.82)
    steps_top = 24
    for i in range(steps_top + 1):
        u = -1.0 + 2.0 * i / steps_top
        x = u * 0.82
        y = -0.92 + 0.13 * (abs(u) ** 1.7)
        pts.append((cx + x * shield_s, shield_cy + y * shield_s))
    # Right side taper down to tip
    steps_side = 28
    for i in range(1, steps_side + 1):
        t = i / steps_side
        y = -0.10 + 1.15 * t
        x = 0.82 * ((1.0 - t) ** 0.72)
        pts.append((cx + x * shield_s, shield_cy + y * shield_s))
    # Left side taper back up from tip
    for i in range(steps_side - 1, -1, -1):
        t = i / steps_side
        y = -0.10 + 1.15 * t
        x = -0.82 * ((1.0 - t) ** 0.72)
        pts.append((cx + x * shield_s, shield_cy + y * shield_s))
    draw.polygon(pts, fill=(255, 255, 255, 255))

    # 8. Crisp deep-teal checkmark centered inside the shield
    chk_pts = [
        (cx - shield_s * 0.36, shield_cy + shield_s * 0.02),
        (cx - shield_s * 0.08, shield_cy + shield_s * 0.31),
        (cx + shield_s * 0.40, shield_cy - shield_s * 0.24),
    ]
    stroke = int(round(w * 0.024))
    draw.line(chk_pts, fill=(0, 69, 65, 255), width=stroke, joint="curve")
    r_cap = stroke * 0.5
    for px, py in (chk_pts[0], chk_pts[2]):
        draw.ellipse([px - r_cap, py - r_cap, px + r_cap, py + r_cap], fill=(0, 69, 65, 255))
    # Smooth round join at vertex
    vx, vy = chk_pts[1]
    draw.ellipse([vx - r_cap, vy - r_cap, vx + r_cap, vy + r_cap], fill=(0, 69, 65, 255))

    composed = Image.alpha_composite(base, fg).convert("RGB")
    final = composed.resize((size, size), Image.Resampling.LANCZOS)
    # Guarantee strictly opaque RGB raw bytes
    return final.tobytes("raw", "RGB")


def _render_pure_python(size: int) -> bytes:
    """Zero-dependency analytical SDF renderer producing opaque RGB bytes."""
    inv = 1.0 / (size - 1)
    cx = size * 0.5
    cy = size * 0.5
    phone_hx = size * 0.205
    phone_hy = size * 0.305
    phone_r = size * 0.056

    bezel = size * 0.026
    scr_top = cy - phone_hy + size * 0.050
    scr_bot = cy + phone_hy - size * 0.044
    scr_cy = (scr_top + scr_bot) * 0.5
    scr_hy = (scr_bot - scr_top) * 0.5
    scr_hx = phone_hx - bezel
    scr_r = size * 0.032

    spk_cy = cy - phone_hy + size * 0.026
    spk_hw = size * 0.044
    spk_hh = size * 0.0075

    ind_cy = cy + phone_hy - size * 0.022
    ind_hw = size * 0.056
    ind_hh = size * 0.0075

    shield_cy = scr_cy + size * 0.002
    shield_s = size * 0.105

    c0x, c0y = cx - shield_s * 0.36, shield_cy + shield_s * 0.02
    c1x, c1y = cx - shield_s * 0.08, shield_cy + shield_s * 0.31
    c2x, c2y = cx + shield_s * 0.40, shield_cy - shield_s * 0.24
    chk_r = size * 0.012

    out = bytearray(size * size * 3)
    idx = 0
    for y in range(size):
        ny = y * inv
        py = y + 0.5
        for x in range(size):
            nx = x * inv
            px = x + 0.5
            r, g, b = _background_color(nx, ny)

            # White phone body
            d_phone = _sd_rounded_box(px, py, cx, cy, phone_hx, phone_hy, phone_r)
            a_phone = 1.0 - _smoothstep(-0.75, 0.75, d_phone)
            if a_phone > 0.0:
                # Inner teal screen cutout
                d_scr = _sd_rounded_box(px, py, cx, scr_cy, scr_hx, scr_hy, scr_r)
                a_scr = 1.0 - _smoothstep(-0.75, 0.75, d_scr)
                # Speaker + home indicator cutouts
                d_spk = _sd_rounded_box(px, py, cx, spk_cy, spk_hw, spk_hh, spk_hh)
                d_ind = _sd_rounded_box(px, py, cx, ind_cy, ind_hw, ind_hh, ind_hh)
                a_cut = max(a_scr, 1.0 - _smoothstep(-0.75, 0.75, min(d_spk, d_ind)))

                # Foreground color inside phone
                pr, pg, pb = WHITE
                if a_cut > 0.0:
                    pr, pg, pb = _lerp_rgb((pr, pg, pb), TEAL_BASE, a_cut)
                # Shield emblem inside screen
                if d_scr < 2.0:
                    d_sh = _sd_shield(px, py, cx, shield_cy, shield_s)
                    a_sh = (1.0 - _smoothstep(-0.8, 0.8, d_sh)) * a_scr
                    if a_sh > 0.0:
                        sr, sg, sb = WHITE
                        d_chk = min(
                            _sd_segment(px, py, c0x, c0y, c1x, c1y),
                            _sd_segment(px, py, c1x, c1y, c2x, c2y),
                        ) - chk_r
                        a_chk = 1.0 - _smoothstep(-0.8, 0.8, d_chk)
                        if a_chk > 0.0:
                            sr, sg, sb = _lerp_rgb((sr, sg, sb), TEAL_BASE, a_chk)
                        pr, pg, pb = _lerp_rgb((pr, pg, pb), (sr, sg, sb), a_sh)

                r, g, b = _lerp_rgb((r, g, b), (pr, pg, pb), a_phone)

            out[idx] = int(max(0, min(255, round(r))))
            out[idx + 1] = int(max(0, min(255, round(g))))
            out[idx + 2] = int(max(0, min(255, round(b))))
            idx += 3
    return bytes(out)


def _png_chunk(tag: bytes, data: bytes) -> bytes:
    crc = zlib.crc32(tag + data) & 0xFFFFFFFF
    return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", crc)


def _encode_rgb_png(width: int, height: int, rgb_bytes: bytes) -> bytes:
    stride = width * 3
    if len(rgb_bytes) != stride * height:
        raise ValueError(f"Expected {stride * height} RGB bytes, got {len(rgb_bytes)}")
    raw = bytearray()
    for y in range(height):
        raw.append(0)  # filter type 0 (None)
        start = y * stride
        raw.extend(rgb_bytes[start : start + stride])
    ihdr = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)  # bit_depth=8, color_type=2 (RGB, opaque)
    idat = zlib.compress(bytes(raw), level=9)
    return b"\x89PNG\r\n\x1a\n" + _png_chunk(b"IHDR", ihdr) + _png_chunk(b"IDAT", idat) + _png_chunk(b"IEND", b"")


def write_asset_catalog(assets_dir: Path, force_pure_python: bool = False) -> dict:
    appicon_dir = assets_dir / "AppIcon.appiconset"
    appicon_dir.mkdir(parents=True, exist_ok=True)

    renderer = "pure_python"
    if not force_pure_python:
        try:
            rgb_bytes = _render_with_pillow(SIZE)
            renderer = "pillow"
        except ImportError:
            rgb_bytes = _render_pure_python(SIZE)
    else:
        rgb_bytes = _render_pure_python(SIZE)

    png_bytes = _encode_rgb_png(SIZE, SIZE, rgb_bytes)
    icon_path = appicon_dir / "AppIcon-1024.png"
    icon_path.write_bytes(png_bytes)

    root_contents = {
        "info": {
            "author": "xcode",
            "version": 1,
        }
    }
    appicon_contents = {
        "images": [
            {
                "filename": "AppIcon-1024.png",
                "idiom": "universal",
                "platform": "ios",
                "size": "1024x1024",
            }
        ],
        "info": {
            "author": "xcode",
            "version": 1,
        },
    }
    (assets_dir / "Contents.json").write_text(json.dumps(root_contents, indent=2) + "\n", encoding="utf-8")
    (appicon_dir / "Contents.json").write_text(json.dumps(appicon_contents, indent=2) + "\n", encoding="utf-8")

    # Verify PNG header explicitly
    w, h, bit_depth, color_type = struct.unpack(">IIBB", png_bytes[16:26])
    assert (w, h, bit_depth, color_type) == (SIZE, SIZE, 8, 2), "AppIcon must be 1024x1024 8-bit opaque RGB"

    return {
        "iconPath": str(icon_path),
        "width": w,
        "height": h,
        "colorType": "RGB_OPAQUE",
        "bytes": len(png_bytes),
        "renderer": renderer,
    }


def main() -> int:
    repo_root = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description="Generate Family Phone iOS AppIcon asset catalog.")
    parser.add_argument(
        "--assets-dir",
        type=Path,
        default=repo_root / "ios" / "FamilyPhone" / "Assets.xcassets",
        help="Path to Assets.xcassets directory.",
    )
    parser.add_argument(
        "--pure-python",
        action="store_true",
        help="Force the pure-Python SDF renderer instead of Pillow.",
    )
    args = parser.parse_args()
    result = write_asset_catalog(args.assets_dir.resolve(), force_pure_python=args.pure_python)
    print(json.dumps(result, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
