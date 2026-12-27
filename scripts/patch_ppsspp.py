#!/usr/bin/env python3
"""Online Arena native PPSSPP v2.0.2 patcher (Vice City Violet/Magenta/Pink theme + Auto-Connect)."""
import argparse
import re
import sys
from pathlib import Path

from generate_icon import apply_icons

# Locked Vice City Cool Nightlife Palette (ZERO blue, ZERO orange/yellow)
COLOR_BG_DEEP = "1B0A33"       # Deepest Violet base
COLOR_BG_VIOLET = "3B146B"     # Deep Violet wavy background
COLOR_SURFACE = "2B104E"       # Dark Violet buttons / cards
COLOR_SURFACE_ALT = "4A1A7A"   # Rich Purple-Violet secondary
COLOR_MAGENTA = "C9349B"       # Magenta highlights / pressed / headers
COLOR_PINK = "F36A78"          # Pink active focus / selected tabs
COLOR_TEXT_MAIN = "FFF2F8"     # Crisp Pink-White text
COLOR_TEXT_MUTED = "D8B4E2"    # Soft Lavender secondary/disabled text

HEX_RE = re.compile(r'^"?(#|0x)([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})"?$')


def pick_rgb_for_key(key: str) -> str:
    k = key.lower()
    if "fg" in k or "text" in k:
        if "disabled" in k or "info" in k or "sub" in k:
            return COLOR_TEXT_MUTED
        return COLOR_TEXT_MAIN
    if "backgroundcolor" in k or "bgstart" in k or "bgend" in k or "wave" in k:
        return COLOR_BG_VIOLET if ("end" in k or "wave" in k or "start" in k) else COLOR_BG_DEEP
    if "popup" in k and "bg" in k:
        return COLOR_BG_DEEP
    if "focused" in k or "selected" in k or "active" in k or "check" in k:
        return COLOR_PINK
    if "highlighted" in k or "down" in k or "header" in k or "title" in k or "accent" in k:
        return COLOR_MAGENTA
    if "disabled" in k:
        return COLOR_SURFACE
    if "bg" in k or "style" in k or "color" in k:
        return COLOR_SURFACE_ALT if "info" in k else COLOR_SURFACE
    return COLOR_MAGENTA


def remap_hex_preserving_alpha(raw_val: str, new_rgb: str) -> str:
    s = raw_val.strip()
    quoted = s.startswith('"') and s.endswith('"')
    m = HEX_RE.match(s)
    if not m:
        return raw_val
    prefix, digits = m.group(1), m.group(2)
    if len(digits) == 8:
        if prefix == "#":
            # #RRGGBBAA format: alpha is last 2 chars
            out = f"#{new_rgb}{digits[6:8]}"
        else:
            # 0xAABBGGRR format: alpha is first 2 chars
            out = f"0x{digits[:2]}{new_rgb}"
    else:
        out = f"{prefix}{new_rgb}"
    return f'"{out}"' if quoted else out


def patch_defaultthemes_ini(ppsspp_dir: Path) -> int:
    ini_path = ppsspp_dir / "assets" / "themes" / "defaultthemes.ini"
    if not ini_path.exists():
        raise FileNotFoundError(f"Missing {ini_path}")

    lines = ini_path.read_text(encoding="utf-8").splitlines(keepends=True)
    in_default = False
    changed = 0
    out_lines = []

    for line in lines:
        stripped = line.strip()
        if stripped.startswith("[") and stripped.endswith("]"):
            in_default = stripped.lower() == "[default]"
            out_lines.append(line)
            continue

        if in_default and "=" in stripped and not stripped.startswith(("#", ";")):
            key_part, val_part = line.split("=", 1)
            key = key_part.strip()
            val_clean = val_part.strip()
            if HEX_RE.match(val_clean):
                new_rgb = pick_rgb_for_key(key)
                new_val = remap_hex_preserving_alpha(val_clean, new_rgb)
                newline = "\n" if line.endswith("\n") else ""
                out_lines.append(f"{key} = {new_val}{newline}")
                changed += 1
                print(f"  [defaultthemes.ini] {key}: {val_clean} -> {new_val}")
                continue

        out_lines.append(line)

    if changed == 0:
        raise RuntimeError("Failed to patch any color keys in [Default] of defaultthemes.ini")

    ini_path.write_text("".join(out_lines), encoding="utf-8")
    return changed


def patch_config_defaults(ppsspp_dir: Path, server_host: str) -> None:
    cfg = ppsspp_dir / "Core" / "Config.cpp"
    if not cfg.exists():
        raise FileNotFoundError(f"Missing {cfg}")
    text = cfg.read_text(encoding="utf-8")

    replacements = [
        # Networking auto-connect defaults (PPSSPP v2.0.2 ConfigSetting + legacy C macros)
        (r'((?:ConfigSetting|C)\(\s*"EnableWlan"\s*,\s*(?:SETTING\(\s*g_Config\s*,\s*bEnableWlan\s*\)|&g_Config\.bEnableWlan)\s*,\s*)(true|false)', r"\1true"),
        (r'((?:ConfigSetting|C)\(\s*"EnableAdhocServer"\s*,\s*(?:SETTING\(\s*g_Config\s*,\s*bEnableAdhocServer\s*\)|&g_Config\.bEnableAdhocServer)\s*,\s*)(true|false)', r"\1false"),
        (r'((?:ConfigSetting|C)\(\s*"proAdhocServer"\s*,\s*(?:SETTING\(\s*g_Config\s*,\s*sProAdhocServer\s*\)|&g_Config\.proAdhocServer)\s*,\s*)"[^"]*"', rf'\1"{server_host}"'),
        (r'(std::string\s+DefaultProAdhocServer\s*\(\s*\)\s*\{\s*return\s+)"[^"]*"(\s*;\s*\})', rf'\1"{server_host}"\2'),
        (r'((?:ConfigSetting|C)\(\s*"PortOffset"\s*,\s*(?:SETTING\(\s*g_Config\s*,\s*iPortOffset\s*\)|&g_Config\.iPortOffset)\s*,\s*)\d+', r"\g<1>10000"),
        # Anti-desync defaults
        (r'((?:ConfigSetting|C)\(\s*"EnableCheats"\s*,\s*(?:SETTING\(\s*g_Config\s*,\s*bEnableCheats\s*\)|&g_Config\.bEnableCheats)\s*,\s*)(true|false)', r"\1false"),
        (r'((?:ConfigSetting|C)\(\s*"RewindSnapshot(?:Interval|Frequency)"\s*,\s*(?:SETTING\(\s*g_Config\s*,\s*iRewindSnapshot(?:Interval|Frequency)\s*\)|&g_Config\.iRewindSnapshot(?:Interval|Frequency))\s*,\s*)\d+', r"\g<1>0"),
        # Ensure Default theme is selected
        (r'((?:ConfigSetting|C)\(\s*"ThemeName"\s*,\s*(?:SETTING\(\s*g_Config\s*,\s*sThemeName\s*\)|&g_Config\.sThemeName)\s*,\s*)"[^"]*"', r'\1"Default"'),
    ]

    for pattern, repl in replacements:
        text, _ = re.subn(pattern, repl, text)

    # Fallback: handle DefaultProAdhocServer constant if used
    text = re.sub(
        r'(const\s+char\s*\*\s*DefaultProAdhocServer\s*=\s*)"[^"]*"',
        rf'\1"{server_host}"',
        text,
    )
    # Ensure AdhocServerRelayMode defaults to Auto
    text = re.sub(
        r'(AdhocServerRelayMode::)(?:Off|No|Yes)(\b)',
        r"\1Auto\2",
        text,
    )

    cfg.write_text(text, encoding="utf-8")
    print(f"Patched Core/Config.cpp with server_host={server_host}")


def patch_android_branding(ppsspp_dir: Path, app_name: str) -> None:
    strings_xml = ppsspp_dir / "android" / "res" / "values" / "strings.xml"
    if not strings_xml.exists():
        raise FileNotFoundError(f"Missing {strings_xml}")
    s_txt = strings_xml.read_text(encoding="utf-8")
    s_txt, n = re.subn(
        r'(<string\s+name="app_name"[^>]*>)[^<]*(</string>)',
        rf"\1{app_name}\2",
        s_txt,
    )
    if n == 0:
        raise RuntimeError("Could not patch app_name in android/res/values/strings.xml")
    strings_xml.write_text(s_txt, encoding="utf-8")

    for gradle_name in ("build.gradle.kts", "build.gradle"):
        gp = ppsspp_dir / "android" / gradle_name
        if gp.exists():
            g_txt = gp.read_text(encoding="utf-8")
            g_txt = re.sub(r'applicationId\s*=?\s*"org\.ppsspp\.ppsspp"', 'applicationId = "org.onlinearena.ppsspp"', g_txt)
            g_txt = re.sub(r"applicationId\s+'org\.ppsspp\.ppsspp'", "applicationId 'org.onlinearena.ppsspp'", g_txt)
            gp.write_text(g_txt, encoding="utf-8")
            print(f"Patched {gp.name} applicationId -> org.onlinearena.ppsspp")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--ppsspp-dir", required=True)
    parser.add_argument("--server-host", required=True)
    parser.add_argument("--app-name", default="Online Arena")
    args = parser.parse_args()

    ppsspp_dir = Path(args.ppsspp_dir).resolve()
    patch_config_defaults(ppsspp_dir, args.server_host)
    theme_count = patch_defaultthemes_ini(ppsspp_dir)
    patch_android_branding(ppsspp_dir, args.app_name)
    apply_icons(ppsspp_dir)
    print(f"PATCHER_TEST_OK (patched {theme_count} theme color entries in defaultthemes.ini)")


if __name__ == "__main__":
    main()
