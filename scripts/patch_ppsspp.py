#!/usr/bin/env python3
"""
Online Arena v2 Resilient Config, Theme, Launcher Overlay & Branding Patcher.

Patches PPSSPP's C++ networking/gameplay/theme defaults, hides the Homebrew tab,
generates custom Obsidian/Silver/Emerald launcher icons, and injects the native
3-screen Android console launcher (OnlineArenaHomeActivity).
"""

import argparse
import re
import shutil
import sys
import xml.sax.saxutils as saxutils
from pathlib import Path

from generate_icon import generate_icons


class PatchError(RuntimeError):
    """Raised when a required target file or pattern cannot be found."""


def read_text(path: Path) -> str:
    if not path.is_file():
        raise PatchError(f"Required file not found: {path}")
    return path.read_text(encoding="utf-8")


def write_text(path: Path, content: str) -> None:
    path.write_text(content, encoding="utf-8")


def escape_cpp_string(value: str) -> str:
    return value.replace("\\", "\\\\").replace('"', '\\"')


def find_config_files(ppsspp_dir: Path) -> list[Path]:
    candidates = [
        ppsspp_dir / "Core" / "Config.cpp",
        ppsspp_dir / "Core" / "ConfigSettings.cpp",
    ]
    existing = [p for p in candidates if p.is_file()]
    if not existing:
        raise PatchError(
            f"Neither Core/Config.cpp nor Core/ConfigSettings.cpp found under {ppsspp_dir}"
        )
    return existing


def patch_config_defaults(ppsspp_dir: Path, server_host: str) -> None:
    config_files = find_config_files(ppsspp_dir)
    escaped_host = escape_cpp_string(server_host)

    patched_wlan = False
    patched_adhoc_server = False
    patched_pro_adhoc_server = False
    patched_port_offset = False
    patched_relay = False
    patched_rewind = False
    patched_cheats = False
    patched_touch_scale = False

    wlan_re = re.compile(
        r'(ConfigSetting\(\s*"EnableWlan"\s*,\s*'
        r'(?:SETTING\(\s*g_Config\s*,\s*bEnableWlan\s*\)|&g_Config\.bEnableWlan)\s*,\s*)'
        r'(true|false)'
    )
    adhoc_server_re = re.compile(
        r'(ConfigSetting\(\s*"EnableAdhocServer"\s*,\s*'
        r'(?:SETTING\(\s*g_Config\s*,\s*bEnableAdhocServer\s*\)|&g_Config\.bEnableAdhocServer)\s*,\s*)'
        r'(true|false)'
    )
    default_pro_adhoc_fn_re = re.compile(
        r'(std::string\s+DefaultProAdhocServer\s*\(\s*\)\s*\{\s*return\s+)"[^"]*"(\s*;\s*\})'
    )
    pro_adhoc_inline_re = re.compile(
        r'(ConfigSetting\(\s*"proAdhocServer"\s*,\s*'
        r'(?:SETTING\(\s*g_Config\s*,\s*sProAdhocServer\s*\)|&g_Config\.proAdhocServer)\s*,\s*)'
        r'"[^"]*"'
    )
    port_offset_re = re.compile(
        r'(ConfigSetting\(\s*"PortOffset"\s*,\s*'
        r'(?:SETTING\(\s*g_Config\s*,\s*iPortOffset\s*\)|&g_Config\.iPortOffset)\s*,\s*)'
        r'\d+'
    )
    relay_mode_re = re.compile(
        r'(ConfigSetting\(\s*"AdhocServerRelayMode"\s*,\s*'
        r'(?:SETTING\(\s*g_Config\s*,\s*iAdhocServerRelayMode\s*\)|&g_Config\.iAdhocServerRelayMode)\s*,\s*)'
        r'(?:\(int\)\s*)?AdhocServerRelayMode::\w+'
    )
    use_packet_relay_re = re.compile(
        r'(ConfigSetting\(\s*"(?:UsePacketRelay|bUsePacketRelay)"\s*,\s*'
        r'(?:SETTING\(\s*g_Config\s*,\s*bUsePacketRelay\s*\)|&g_Config\.bUsePacketRelay)\s*,\s*)'
        r'(true|false)'
    )
    rewind_re = re.compile(
        r'(ConfigSetting\(\s*"RewindSnapshot(?:Interval|Frequency)"\s*,\s*'
        r'(?:SETTING\(\s*g_Config\s*,\s*iRewindSnapshot(?:Interval|Frequency)\s*\)|&g_Config\.iRewindSnapshot(?:Interval|Frequency))\s*,\s*)'
        r'\d+'
    )
    cheats_re = re.compile(
        r'(ConfigSetting\(\s*"EnableCheats"\s*,\s*'
        r'(?:SETTING\(\s*g_Config\s*,\s*bEnableCheats\s*\)|&g_Config\.bEnableCheats)\s*,\s*)'
        r'(true|false)'
    )
    touch_scale_re = re.compile(
        r'(static\s+constexpr\s+float\s+defaultControlScale\s*=\s*)[0-9.]+f(\s*;)'
    )

    for path in config_files:
        text = read_text(path)
        original = text

        if wlan_re.search(text):
            text, n = wlan_re.subn(r"\g<1>true", text, count=1)
            if n:
                patched_wlan = True

        if adhoc_server_re.search(text):
            text, n = adhoc_server_re.subn(r"\g<1>false", text, count=1)
            if n:
                patched_adhoc_server = True

        if default_pro_adhoc_fn_re.search(text):
            text, n = default_pro_adhoc_fn_re.subn(
                rf'\g<1>"{escaped_host}"\g<2>', text, count=1
            )
            if n:
                patched_pro_adhoc_server = True
        elif pro_adhoc_inline_re.search(text):
            text, n = pro_adhoc_inline_re.subn(
                rf'\g<1>"{escaped_host}"', text, count=1
            )
            if n:
                patched_pro_adhoc_server = True

        if port_offset_re.search(text):
            text, n = port_offset_re.subn(r"\g<1>10000", text, count=1)
            if n:
                patched_port_offset = True

        if relay_mode_re.search(text):
            text, n = relay_mode_re.subn(
                r"\g<1>(int)AdhocServerRelayMode::Auto", text, count=1
            )
            if n:
                patched_relay = True
        elif use_packet_relay_re.search(text):
            text, n = use_packet_relay_re.subn(r"\g<1>true", text, count=1)
            if n:
                patched_relay = True

        if rewind_re.search(text):
            text, n = rewind_re.subn(r"\g<1>0", text, count=1)
            if n:
                patched_rewind = True

        if cheats_re.search(text):
            text, n = cheats_re.subn(r"\g<1>false", text, count=1)
            if n:
                patched_cheats = True

        if touch_scale_re.search(text):
            text, n = touch_scale_re.subn(r"\g<1>1.22f\g<2>", text, count=1)
            if n:
                patched_touch_scale = True

        if text != original:
            write_text(path, text)
            print(f"[patch_ppsspp] Updated {path.relative_to(ppsspp_dir)}")

    missing = []
    if not patched_wlan:
        missing.append("EnableWlan (bEnableWlan)")
    if not patched_adhoc_server:
        missing.append("EnableAdhocServer (bEnableAdhocServer)")
    if not patched_pro_adhoc_server:
        missing.append("proAdhocServer (DefaultProAdhocServer / inline default)")
    if not patched_port_offset:
        missing.append("PortOffset (iPortOffset)")
    if not patched_relay:
        missing.append("Packet relay (AdhocServerRelayMode / bUsePacketRelay)")
    if not patched_rewind:
        missing.append("RewindSnapshotInterval (iRewindSnapshotInterval)")
    if not patched_cheats:
        missing.append("EnableCheats (bEnableCheats)")
    if not patched_touch_scale:
        missing.append("defaultControlScale")

    if missing:
        raise PatchError(
            "Failed to locate required C++ config pattern(s): " + ", ".join(missing)
        )

    print(
        "[patch_ppsspp] C++ defaults patched: "
        f"bEnableWlan=true, bEnableAdhocServer=false, proAdhocServer={server_host}, "
        "iPortOffset=10000, relay=Auto, rewind=0, cheats=false, touchScale=1.22f"
    )


def patch_ui_theme(ppsspp_dir: Path) -> None:
    theme_cpp = ppsspp_dir / "UI" / "Theme.cpp"
    text = read_text(theme_cpp)

    replacements = [
        (r"(uint32_t\s+uItemStyleFg\s*=\s*)0x[0-9A-Fa-f]+(\s*;)", r"\g<1>0xFFF0E8E2\g<2>"),
        (r"(uint32_t\s+uItemStyleBg\s*=\s*)0x[0-9A-Fa-f]+(\s*;)", r"\g<1>0xCC2C221B\g<2>"),
        (r"(uint32_t\s+uItemFocusedStyleBg\s*=\s*)0x[0-9A-Fa-f]+(\s*;)", r"\g<1>0xFF81B910\g<2>"),
        (r"(uint32_t\s+uItemDownStyleBg\s*=\s*)0x[0-9A-Fa-f]+(\s*;)", r"\g<1>0xFF699605\g<2>"),
        (r"(uint32_t\s+uPopupStyleBg\s*=\s*)0x[0-9A-Fa-f]+(\s*;)", r"\g<1>0xFF2C221B\g<2>"),
        (r"(uint32_t\s+uBackgroundColor\s*=\s*)0x[0-9A-Fa-f]+(\s*;)", r"\g<1>0xFF110E0B\g<2>"),
        (r"(uint32_t\s+uPopupSliderFocusedColor\s*=\s*)0x[0-9A-Fa-f]+(\s*;)", r"\g<1>0xFF81B910\g<2>"),
    ]

    for pattern, repl in replacements:
        if not re.search(pattern, text):
            raise PatchError(f"Theme color pattern not found in UI/Theme.cpp: {pattern}")
        text = re.sub(pattern, repl, text, count=1)

    write_text(theme_cpp, text)
    print("[patch_ppsspp] Updated UI/Theme.cpp to Obsidian + Titanium Silver + Emerald Green.")


def patch_main_screen(ppsspp_dir: Path) -> None:
    main_screen_cpp = ppsspp_dir / "UI" / "MainScreen.cpp"
    text = read_text(main_screen_cpp)

    homebrew_re = re.compile(
        r'([ \t]*CreateBrowserTab\([^;\n]*"Homebrew & Demos"[^;\n]*;\s*)'
    )
    if not homebrew_re.search(text):
        raise PatchError('Could not find "Homebrew & Demos" tab creation in UI/MainScreen.cpp')

    updated = homebrew_re.sub(
        r"// [Online Arena] Hidden Homebrew & Demos tab\n\t\t// \g<1>", text, count=1
    )
    write_text(main_screen_cpp, updated)
    print("[patch_ppsspp] Hidden 'Homebrew & Demos' tab in UI/MainScreen.cpp.")


def patch_android_strings(ppsspp_dir: Path, app_name: str) -> None:
    strings_xml = ppsspp_dir / "android" / "res" / "values" / "strings.xml"
    text = read_text(strings_xml)

    escaped_name = saxutils.escape(app_name)
    pattern = re.compile(r'(<string\s+name="app_name"\s*>)([^<]*)(</string>)')
    if not pattern.search(text):
        raise PatchError(f'Could not find <string name="app_name"> in {strings_xml}')

    updated, count = pattern.subn(rf"\g<1>{escaped_name}\g<3>", text, count=1)
    if count == 0:
        raise PatchError(f"Failed to replace app_name in {strings_xml}")

    write_text(strings_xml, updated)
    print(f"[patch_ppsspp] Updated app_name to '{app_name}' in {strings_xml.relative_to(ppsspp_dir)}")


def patch_android_gradle(ppsspp_dir: Path, application_id: str = "org.onlinearena.ppsspp") -> None:
    gradle_kts = ppsspp_dir / "android" / "build.gradle.kts"
    gradle_groovy = ppsspp_dir / "android" / "build.gradle"

    if gradle_kts.is_file():
        gradle_path = gradle_kts
    elif gradle_groovy.is_file():
        gradle_path = gradle_groovy
    else:
        raise PatchError(
            f"Neither android/build.gradle.kts nor android/build.gradle found under {ppsspp_dir}"
        )

    text = read_text(gradle_path)
    app_id_re = re.compile(
        r"""(applicationId\s*(?:=|\s)\s*)(["'])org\.ppsspp\.ppsspp\2"""
    )

    if not app_id_re.search(text):
        raise PatchError(f"Could not find applicationId 'org.ppsspp.ppsspp' in {gradle_path}")

    updated, count = app_id_re.subn(rf'\g<1>\g<2>{application_id}\g<2>', text)
    if count == 0:
        raise PatchError(f"Failed to update applicationId in {gradle_path}")

    write_text(gradle_path, updated)
    print(
        f"[patch_ppsspp] Updated {count} applicationId occurrence(s) to "
        f"'{application_id}' in {gradle_path.relative_to(ppsspp_dir)}"
    )


def inject_android_overlay(ppsspp_dir: Path, overlay_dir: Path, server_host: str) -> None:
    if not overlay_dir.is_dir():
        raise PatchError(f"android_overlay directory not found: {overlay_dir}")

    java_src = overlay_dir / "java"
    assets_src = overlay_dir / "assets"
    if not java_src.is_dir() or not assets_src.is_dir():
        raise PatchError(f"android_overlay must contain java/ and assets/: {overlay_dir}")

    android_dir = ppsspp_dir / "android"
    java_dst = android_dir / "src"
    assets_dst = ppsspp_dir / "assets"

    copied_java = 0
    for src_file in java_src.rglob("*.java"):
        rel = src_file.relative_to(java_src)
        dst_file = java_dst / rel
        dst_file.parent.mkdir(parents=True, exist_ok=True)
        content = src_file.read_text(encoding="utf-8")
        content = content.replace("__OA_SERVER_HOST__", escape_cpp_string(server_host))
        dst_file.write_text(content, encoding="utf-8")
        copied_java += 1

    copied_assets = 0
    for src_file in assets_src.rglob("*"):
        if src_file.is_file():
            rel = src_file.relative_to(assets_src)
            dst_file = assets_dst / rel
            dst_file.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(src_file, dst_file)
            copied_assets += 1

    print(f"[patch_ppsspp] Injected {copied_java} Java file(s) and {copied_assets} WebView asset(s).")

    # Patch AndroidManifest.xml so OnlineArenaHomeActivity is the MAIN/LAUNCHER activity
    manifest_path = android_dir / "AndroidManifest.xml"
    manifest = read_text(manifest_path)

    launcher_filter_re = re.compile(
        r'\s*<intent-filter>\s*'
        r'<action\s+android:name="android\.intent\.action\.MAIN"\s*/>\s*'
        r'<category\s+android:name="android\.intent\.category\.LAUNCHER"\s*/>\s*'
        r'(?:<category\s+android:name="android\.intent\.category\.LEANBACK_LAUNCHER"\s*/>\s*)?'
        r'</intent-filter>'
    )
    if not launcher_filter_re.search(manifest):
        raise PatchError(f"Could not find MAIN/LAUNCHER intent-filter in {manifest_path}")

    manifest = launcher_filter_re.sub("", manifest, count=1)

    home_activity_xml = (
        '\n        <activity\n'
        '            android:name=".OnlineArenaHomeActivity"\n'
        '            android:configChanges="locale|keyboard|keyboardHidden|navigation|uiMode|orientation|screenSize|screenLayout|smallestScreenSize|density"\n'
        '            android:screenOrientation="sensorLandscape"\n'
        '            android:theme="@style/Theme.AppCompat.NoActionBar"\n'
        '            android:exported="true">\n'
        '            <intent-filter>\n'
        '                <action android:name="android.intent.action.MAIN" />\n'
        '                <category android:name="android.intent.category.LAUNCHER" />\n'
        '                <category android:name="android.intent.category.LEANBACK_LAUNCHER" />\n'
        '            </intent-filter>\n'
        '        </activity>\n'
    )

    if 'android:name=".PpssppActivity"' not in manifest:
        raise PatchError(f"Could not find .PpssppActivity in {manifest_path}")

    manifest = manifest.replace(
        '<activity\n            android:name=".PpssppActivity"',
        home_activity_xml + '        <activity\n            android:name=".PpssppActivity"',
        1,
    )
    write_text(manifest_path, manifest)
    print("[patch_ppsspp] Updated AndroidManifest.xml with OnlineArenaHomeActivity as MAIN/LAUNCHER.")


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Patch PPSSPP networking defaults, theme, icons, and Online Arena v2 launcher."
    )
    parser.add_argument(
        "--ppsspp-dir",
        required=True,
        type=Path,
        help="Path to the cloned PPSSPP source repository.",
    )
    parser.add_argument(
        "--server-host",
        required=True,
        help="Public IP or domain of the 24/7 adhocctl_server / aemu_postoffice host.",
    )
    parser.add_argument(
        "--app-name",
        default="Online Arena",
        help='Android app name to set in strings.xml (default: "Online Arena").',
    )
    parser.add_argument(
        "--overlay-dir",
        type=Path,
        default=Path(__file__).resolve().parent.parent / "android_overlay",
        help="Path to android_overlay directory.",
    )
    return parser.parse_args()


def main() -> int:
    args = parse_args()
    ppsspp_dir = args.ppsspp_dir.resolve()
    overlay_dir = args.overlay_dir.resolve()
    server_host = args.server_host.strip()
    app_name = args.app_name.strip()

    if not ppsspp_dir.is_dir():
        print(f"ERROR: --ppsspp-dir does not exist or is not a directory: {ppsspp_dir}", file=sys.stderr)
        return 1
    if not server_host:
        print("ERROR: --server-host must not be empty.", file=sys.stderr)
        return 1
    if not app_name:
        print("ERROR: --app-name must not be empty.", file=sys.stderr)
        return 1

    try:
        patch_config_defaults(ppsspp_dir, server_host)
        patch_ui_theme(ppsspp_dir)
        patch_main_screen(ppsspp_dir)
        patch_android_strings(ppsspp_dir, app_name)
        patch_android_gradle(ppsspp_dir)
        generate_icons(ppsspp_dir / "android")
        inject_android_overlay(ppsspp_dir, overlay_dir, server_host)
    except PatchError as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1

    print("[patch_ppsspp] All Online Arena v2 patches applied successfully.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
