#!/usr/bin/env python3
"""Pure-Python PNG generator for the Online Arena Pink/Magenta/Deep-Violet app icon."""
import math
import os
import struct
import zlib
from pathlib import Path

def write_png(path: Path, width: int, height: int, rgba_bytes: bytes) -> None:
    def chunk(tag: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    raw = bytearray()
    stride = width * 4
    for y in range(height):
        raw.append(0)
        raw.extend(rgba_bytes[y * stride : (y + 1) * stride])

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(bytes(raw), 9)) + chunk(b"IEND", b"")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(png)

def lerp(a: float, b: float, t: float) -> int:
    return max(0, min(255, int(round(a + (b - a) * t))))

def render_icon(size: int) -> bytes:
    buf = bytearray(size * size * 4)
    cx = cy = (size - 1) / 2.0
    max_r = size * 0.48
    # Palette: Deep Violet (#1B0A33 -> #3B146B), Magenta (#C9349B), Pink (#F36A78)
    for y in range(size):
        ny = (y - cy) / max_r
        for x in range(size):
            nx = (x - cx) / max_r
            # Rounded square mask
            ax, ay = abs(nx), abs(ny)
            corner = max(0.0, ax - 0.68) ** 2 + max(0.0, ay - 0.68) ** 2
            alpha = 255 if (ax <= 0.96 and ay <= 0.96 and corner <= 0.28 ** 2) else 0

            # Background diagonal gradient: Deep Violet -> Rich Violet
            gt = max(0.0, min(1.0, (nx + ny + 1.8) / 3.6))
            r = lerp(27, 59, gt)
            g = lerp(10, 20, gt)
            b = lerp(51, 107, gt)

            # Outer glowing Magenta -> Pink ring
            dist = math.hypot(nx, ny)
            if 0.72 <= dist <= 0.84:
                rt = max(0.0, min(1.0, (nx + 1.0) / 2.0))
                r = lerp(201, 243, rt)  # #C9349B -> #F36A78
                g = lerp(52, 106, rt)
                b = lerp(155, 120, rt)

            # Bold geometric "O" (left) and "A" (right) monogram in Pink/White
            # Left "O" ring centered at (-0.28, 0.0)
            od = math.hypot((nx + 0.28) * 1.15, ny * 0.95)
            in_o = 0.20 <= od <= 0.34

            # Right "A" centered at (+0.28, 0.0)
            ax_local = nx - 0.28
            in_a_left = (-0.34 <= ny <= 0.34) and abs(ax_local + (ny + 0.34) * 0.38) <= 0.065
            in_a_right = (-0.34 <= ny <= 0.34) and abs(ax_local - (ny + 0.34) * 0.38) <= 0.065
            in_a_bar = (0.04 <= ny <= 0.14) and abs(ax_local) <= 0.18

            if in_o or in_a_left or in_a_right or in_a_bar:
                mt = max(0.0, min(1.0, (ny + 0.35) / 0.70))
                r = lerp(255, 243, mt)  # Crisp Pink-White -> #F36A78
                g = lerp(230, 106, mt)
                b = lerp(242, 120, mt)

            idx = (y * size + x) * 4
            buf[idx : idx + 4] = bytes((r, g, b, alpha))
    return bytes(buf)

def apply_icons(ppsspp_dir: Path) -> None:
    res_dir = ppsspp_dir / "android" / "res"
    mipmap_sizes = {
        "mipmap-mdpi": 48,
        "mipmap-hdpi": 72,
        "mipmap-xhdpi": 96,
        "mipmap-xxhdpi": 144,
        "mipmap-xxxhdpi": 192,
    }
    cache = {}
    for folder, sz in mipmap_sizes.items():
        d = res_dir / folder
        if not d.exists():
            continue
        if sz not in cache:
            cache[sz] = render_icon(sz)
        for png in d.glob("ic_launcher*.png"):
            write_png(png, sz, sz, cache[sz])
    # Update adaptive icon background color to Deep Violet (#1B0A33) if present
    for xml in res_dir.rglob("ic_launcher_background*.xml"):
        txt = xml.read_text(encoding="utf-8", errors="ignore")
        if "#" in txt:
            import re
            txt = re.sub(r"#[0-9A-Fa-f]{6,8}", "#1B0A33", txt, count=1)
            xml.write_text(txt, encoding="utf-8")

if __name__ == "__main__":
    import sys
    apply_icons(Path(sys.argv[1]))
    print("Online Arena Pink/Magenta/Violet icons generated.")
