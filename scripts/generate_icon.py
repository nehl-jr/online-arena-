#!/usr/bin/env python3
"""
Pure-Python stdlib PNG icon generator for Online Arena.

Generates a dark obsidian (#0B0E11) icon with a brushed titanium silver (#E2E8F0)
shield and glowing emerald green (#10B981) "OA" emblem, replacing PPSSPP's
launcher icons in android/normal/res/mipmap-* and android/res/mipmap-*.
"""

import argparse
import math
import struct
import zlib
from pathlib import Path

OBSIDIAN = (11, 14, 17)         # #0B0E11
SLATE = (27, 34, 44)            # #1B222C
SILVER = (226, 232, 240)        # #E2E8F0
SILVER_DIM = (148, 163, 184)    # #94A3B8
EMERALD = (16, 185, 129)        # #10B981
EMERALD_GLOW = (52, 211, 153)   # #34D399

DENSITY_SIZES = {
    "mdpi": (48, 108),
    "hdpi": (72, 162),
    "xhdpi": (96, 216),
    "xxhdpi": (144, 324),
    "xxxhdpi": (192, 432),
}


def clamp(v: float, lo: float = 0.0, hi: float = 1.0) -> float:
    return lo if v < lo else (hi if v > hi else v)


def lerp(a: float, b: float, t: float) -> float:
    return a + (b - a) * t


def blend(bg: tuple[int, int, int, int], fg: tuple[int, int, int, int], alpha: float) -> tuple[int, int, int, int]:
    a = clamp(alpha) * (fg[3] / 255.0)
    if a <= 0.0:
        return bg
    inv = 1.0 - a
    r = int(round(fg[0] * a + bg[0] * inv))
    g = int(round(fg[1] * a + bg[1] * inv))
    b = int(round(fg[2] * a + bg[2] * inv))
    out_a = int(round(clamp(a + (bg[3] / 255.0) * inv) * 255.0))
    return (r, g, b, out_a)


def dist_segment(px: float, py: float, x1: float, y1: float, x2: float, y2: float) -> float:
    dx, dy = x2 - x1, y2 - y1
    len_sq = dx * dx + dy * dy
    if len_sq == 0.0:
        return math.hypot(px - x1, py - y1)
    t = clamp(((px - x1) * dx + (py - y1) * dy) / len_sq)
    return math.hypot(px - (x1 + t * dx), py - (y1 + t * dy))


def shield_sdf(nx: float, ny: float) -> float:
    """Signed distance to a crisp tactical shield centered at (0, 0), ~[-0.65, 0.65]."""
    ax = abs(nx)
    if ny < -0.58:
        # Top edge with slight crown curve
        crown_y = -0.58 + 0.06 * (ax / 0.56) ** 2
        if ax <= 0.56:
            return crown_y - ny
        return math.hypot(ax - 0.56, ny - (-0.52))
    if ny <= 0.05:
        # Upper vertical-tapered sides
        edge_x = lerp(0.56, 0.50, (ny + 0.58) / 0.63)
        return ax - edge_x
    if ny <= 0.72:
        # Lower pointed taper
        t = (ny - 0.05) / 0.67
        edge_x = lerp(0.50, 0.0, t ** 1.18)
        return (ax - edge_x) * 0.85
    return math.hypot(ax, ny - 0.72)


def oa_emblem_dist(nx: float, ny: float) -> float:
    """Distance to the 'OA' monogram inside the shield."""
    # 'O' centered at (-0.17, -0.02), rx=0.14, ry=0.20
    ox = (nx + 0.17) / 0.135
    oy = (ny + 0.02) / 0.195
    r_o = math.hypot(ox, oy)
    d_o = abs(r_o - 1.0) * 0.15

    # 'A' centered around (+0.17, -0.02): apex (0.17, -0.22), left (0.04, 0.18), right (0.30, 0.18)
    d_a_left = dist_segment(nx, ny, 0.17, -0.21, 0.045, 0.18)
    d_a_right = dist_segment(nx, ny, 0.17, -0.21, 0.295, 0.18)
    d_a_bar = dist_segment(nx, ny, 0.09, 0.04, 0.25, 0.04)
    d_a = min(d_a_left, d_a_right, d_a_bar)
    return min(d_o, d_a)


def render_icon(size: int, round_mask: bool = False, transparent_bg: bool = False) -> bytes:
    """Render RGBA PNG bytes of size x size."""
    rows = bytearray()
    half = size / 2.0
    scale = 0.68 if transparent_bg else 0.92
    aa = 1.6 / (half * scale)

    for y in range(size):
        rows.append(0)  # PNG filter type 0 (None)
        for x in range(size):
            nx = (x + 0.5 - half) / (half * scale)
            ny = (y + 0.5 - half) / (half * scale)

            if transparent_bg:
                px = (0, 0, 0, 0)
            else:
                # Obsidian radial backdrop
                radial = clamp(1.0 - math.hypot(nx, ny) * 0.55)
                bg_r = int(lerp(OBSIDIAN[0], SLATE[0], radial * 0.65))
                bg_g = int(lerp(OBSIDIAN[1], SLATE[1], radial * 0.65))
                bg_b = int(lerp(OBSIDIAN[2], SLATE[2], radial * 0.65))
                px = (bg_r, bg_g, bg_b, 255)

            sd = shield_sdf(nx, ny)
            # Shield fill
            if sd < aa:
                fill_alpha = clamp((aa - sd) / (2.0 * aa))
                # Brushed titanium diagonal sheen
                sheen = 0.5 + 0.5 * math.sin((nx * 0.8 + ny * 0.5) * 4.5)
                sh_r = int(lerp(SLATE[0], 38, sheen * 0.45))
                sh_g = int(lerp(SLATE[1], 47, sheen * 0.45))
                sh_b = int(lerp(SLATE[2], 62, sheen * 0.45))
                px = blend(px, (sh_r, sh_g, sh_b, 255), fill_alpha)

            # Brushed Titanium Silver shield border
            border_dist = abs(sd + 0.03)
            if border_dist < 0.045 + aa:
                b_alpha = clamp((0.045 + aa - border_dist) / (2.0 * aa))
                grad = clamp(0.5 - ny * 0.5)
                br = int(lerp(SILVER_DIM[0], SILVER[0], grad))
                bg_c = int(lerp(SILVER_DIM[1], SILVER[1], grad))
                bb = int(lerp(SILVER_DIM[2], SILVER[2], grad))
                px = blend(px, (br, bg_c, bb, 255), b_alpha)

            # Glowing Emerald Green "OA" emblem
            if sd < -0.04:
                ed = oa_emblem_dist(nx, ny)
                # Soft emerald glow
                if ed < 0.14:
                    glow = clamp(1.0 - ed / 0.14) ** 2.2
                    px = blend(px, (EMERALD[0], EMERALD[1], EMERALD[2], 255), glow * 0.45)
                # Crisp core stroke
                stroke_w = 0.038
                if ed < stroke_w + aa:
                    s_alpha = clamp((stroke_w + aa - ed) / (2.0 * aa))
                    em_grad = clamp(0.5 - ny * 1.4)
                    er = int(lerp(EMERALD[0], EMERALD_GLOW[0], em_grad))
                    eg = int(lerp(EMERALD[1], EMERALD_GLOW[1], em_grad))
                    eb = int(lerp(EMERALD[2], EMERALD_GLOW[2], em_grad))
                    px = blend(px, (er, eg, eb, 255), s_alpha)

            if round_mask and not transparent_bg:
                r_dist = math.hypot((x + 0.5 - half) / half, (y + 0.5 - half) / half)
                if r_dist > 0.96:
                    mask_a = clamp((1.0 - r_dist) / 0.04)
                    px = (px[0], px[1], px[2], int(px[3] * mask_a))

            rows.extend(px)

    return encode_png(size, size, bytes(rows))


def encode_png(width: int, height: int, raw_scanlines: bytes) -> bytes:
    def chunk(tag: bytes, data: bytes) -> bytes:
        crc = zlib.crc32(tag + data) & 0xFFFFFFFF
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", crc)

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)  # 8-bit RGBA
    idat = zlib.compress(raw_scanlines, level=9)
    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", ihdr)
        + chunk(b"IDAT", idat)
        + chunk(b"IEND", b"")
    )


def generate_icons(android_dir: Path) -> None:
    res_roots = []
    for rel in ("normal/res", "res"):
        candidate = android_dir / rel
        if candidate.is_dir():
            res_roots.append(candidate)

    if not res_roots:
        raise FileNotFoundError(f"No Android res/ directory found under {android_dir}")

    written = 0
    for res_root in res_roots:
        # Only populate mipmap directories if they exist or for normal/res
        has_mipmaps = any((res_root / f"mipmap-{d}").is_dir() for d in DENSITY_SIZES)
        if not has_mipmaps and res_root.name == "res" and (android_dir / "normal" / "res").is_dir():
            continue

        for density, (legacy_px, fg_px) in DENSITY_SIZES.items():
            mipmap_dir = res_root / f"mipmap-{density}"
            mipmap_dir.mkdir(parents=True, exist_ok=True)
            (mipmap_dir / "ic_launcher.png").write_bytes(render_icon(legacy_px, round_mask=False))
            (mipmap_dir / "ic_launcher_round.png").write_bytes(render_icon(legacy_px, round_mask=True))
            (mipmap_dir / "ic_launcher_foreground.png").write_bytes(render_icon(fg_px, transparent_bg=True))
            written += 3

        bg_xml = res_root / "values" / "ic_launcher_background.xml"
        if bg_xml.is_file():
            bg_xml.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                '<resources>\n'
                '    <color name="ic_launcher_background">#0B0E11</color>\n'
                '</resources>\n',
                encoding="utf-8",
            )

    playstore_icon = android_dir / "src" / "normal" / "ic_launcher-playstore.png"
    if playstore_icon.parent.is_dir():
        playstore_icon.write_bytes(render_icon(512, round_mask=False))
        written += 1

    print(f"[generate_icon] Generated {written} custom Online Arena icon asset(s).")


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate Online Arena launcher icons.")
    parser.add_argument("--android-dir", required=True, type=Path, help="Path to PPSSPP's android/ directory.")
    args = parser.parse_args()
    generate_icons(args.android_dir.resolve())
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
