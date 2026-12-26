#!/usr/bin/env python3
"""
Resilient Config & Branding Patcher for Online Arena PPSSPP builds.

Patches PPSSPP's networking defaults so the resulting Android APK connects
out-of-the-box to the configured 24/7 Ad-Hoc / aemu_postoffice relay server,
and updates the Android app name and applicationId for side-by-side install.
"""

import argparse
import re
import sys
import xml.sax.saxutils as saxutils
from pathlib import Path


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

    if missing:
        raise PatchError(
            "Failed to locate required networking config pattern(s): "
            + ", ".join(missing)
        )

    print(
        "[patch_ppsspp] Networking defaults patched: "
        f"bEnableWlan=true, bEnableAdhocServer=false, proAdhocServer={server_host}, "
        "iPortOffset=10000, relay=Auto/enabled"
    )


def patch_android_strings(ppsspp_dir: Path, app_name: str) -> None:
    strings_xml = ppsspp_dir / "android" / "res" / "values" / "strings.xml"
    text = read_text(strings_xml)

    escaped_name = saxutils.escape(app_name)
    pattern = re.compile(r'(<string\s+name="app_name"\s*>)([^<]*)(</string>)')
    if not pattern.search(text):
        raise PatchError(
            f'Could not find <string name="app_name"> in {strings_xml}'
        )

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
    # Match both Kotlin DSL: applicationId = "org.ppsspp.ppsspp"
    # and Groovy DSL:        applicationId 'org.ppsspp.ppsspp' or "org.ppsspp.ppsspp"
    app_id_re = re.compile(
        r"""(applicationId\s*(?:=|\s)\s*)(["'])org\.ppsspp\.ppsspp\2"""
    )

    if not app_id_re.search(text):
        raise PatchError(
            f"Could not find applicationId 'org.ppsspp.ppsspp' in {gradle_path}"
        )

    updated, count = app_id_re.subn(rf'\g<1>\g<2>{application_id}\g<2>', text)
    if count == 0:
        raise PatchError(f"Failed to update applicationId in {gradle_path}")

    write_text(gradle_path, updated)
    print(
        f"[patch_ppsspp] Updated {count} applicationId occurrence(s) to "
        f"'{application_id}' in {gradle_path.relative_to(ppsspp_dir)}"
    )


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Patch PPSSPP networking defaults and Android branding for Online Arena."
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
    return parser.parse_args()


def main() -> int:
    args = parse_args()
    ppsspp_dir = args.ppsspp_dir.resolve()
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
        patch_android_strings(ppsspp_dir, app_name)
        patch_android_gradle(ppsspp_dir)
    except PatchError as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1

    print("[patch_ppsspp] All patches applied successfully.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
