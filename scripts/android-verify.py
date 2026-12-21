#!/usr/bin/env python3
"""Check what the Android build ships, as CI and the release build do.

    scripts/android-verify.py deps
        The native library's crates, on both Android targets, include none
        of the desktop's own (windowing, tray, D-Bus, X11, Wayland, audio,
        the OpenH264 decoder).

    scripts/android-verify.py apk APP.apk [--release] [--abis A,B] [--summary OUT.json]
        Exactly the two ABIs (or those of --abis: the website's APK holds
        arm64-v8a alone); every native library 16 KB aligned in its ELF
        segments and stored uncompressed at a 16 KB offset in the APK; the
        engine's library linked against Android's system libraries only;
        the merged manifest's package, SDK levels, permissions (an allow
        list: no INTERNET) and exported components; with --release, not
        debuggable. --summary writes what was found, for a release's
        metadata.

    scripts/android-verify.py aab APP.aab
        The bundle's ABIs and its native libraries' alignment.

    --version-name and --version-code (apk) check the build against a tag.

Standard library only, plus cargo (deps) and the SDK's aapt2 (apk), found
through ANDROID_HOME, ANDROID_SDK_ROOT or ~/android-sdk, or given by --aapt2.
Exits 1, saying what failed, if anything does.
"""
import argparse
import json
import os
import re
import struct
import subprocess
import sys
import zipfile
from pathlib import Path

PACKAGE = "eu.animaengine.android"
MIN_SDK = 26
TARGET_SDK = 37
ABIS = {"arm64-v8a": 183, "x86_64": 62}  # ABI -> ELF e_machine (EM_AARCH64, EM_X86_64)
RUST_TARGETS = ["aarch64-linux-android", "x86_64-linux-android"]
PAGE = 0x4000  # 16 KB

# The libraries the APK may hold, per ABI: the engine and two of AndroidX's.
NATIVE_LIBS = {"libanima_android.so", "libandroidx.graphics.path.so", "libdatastore_shared_counter.so"}
# What the engine's library may link: Android's own, nothing bundled beside it.
# EGL and GLES are opened at run time by wgpu, not linked.
SYSTEM_LIBS = {"libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so", "libmediandk.so"}

PERMISSIONS = {
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
    "android.permission.POST_NOTIFICATIONS",
    # AndroidX's own signature permission for receivers it registers unexported.
    f"{PACKAGE}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
}
# Exported component -> the permission a caller needs (None: anyone, as a launcher does).
EXPORTED = {
    f"{PACKAGE}.MainActivity": None,
    f"{PACKAGE}.WallpaperSettings": None,
    f"{PACKAGE}.FloatingTileSettings": None,
    f"{PACKAGE}.wallpaper.AnimaWallpaperService": "android.permission.BIND_WALLPAPER",
    f"{PACKAGE}.floating.FloatingTileService": "android.permission.BIND_QUICK_SETTINGS_TILE",
    "androidx.profileinstaller.ProfileInstallReceiver": "android.permission.DUMP",
}
# What `debugImplementation` adds, exported: Compose's previews, and the
# empty activity Compose's UI tests run in. Never in a release build.
DEBUG_EXPORTED = {
    "androidx.compose.ui.tooling.PreviewActivity": None,
    "androidx.activity.ComponentActivity": None,
}
# Top-level APK entries a build may have; anything else was packaged by mistake.
APK_ENTRIES = re.compile(
    r"^(AndroidManifest\.xml|classes\d*\.dex|resources\.arsc|DebugProbesKt\.bin"
    r"|(res|lib|META-INF|kotlin)/.+|assets/(THIRD-PARTY-LICENSES\.txt|dexopt/.+))$"
)

# The desktop's crates (Cargo.toml's `desktop`, `video` and `audio`
# features, its Windows-only dependencies) and what only they bring in.
# egui and egui-wgpu are not among them: the library paints the hearts and
# speech bubbles with them (`overlay`); egui-winit, which the desktop's
# windows need, is.
DESKTOP_CRATES = {
    "winit", "egui-winit", "egui-phosphor", "async-io", "futures-lite",
    "x11rb", "x11rb-protocol", "x11-dl", "ksni", "zbus", "wayland-client", "wayland-protocols",
    "wayland-protocols-wlr", "wayland-sys", "smithay-client-toolkit", "xkbcommon-dl",
    "accesskit_unix", "accesskit_winit", "global-hotkey", "windows-sys", "openh264",
    "openh264-sys2", "rodio", "cpal", "alsa", "alsa-sys",
}

failures: list[str] = []


def fail(message: str) -> None:
    failures.append(message)
    print(f"FAIL {message}")


def ok(message: str) -> None:
    print(f"ok   {message}")


# --- the crates ---------------------------------------------------------------


def check_deps() -> None:
    for target in RUST_TARGETS:
        out = subprocess.run(
            ["cargo", "tree", "--locked", "-p", "anima-android", "--target", target,
             "-e", "normal", "--prefix", "none", "--format", "{p}"],
            check=True, capture_output=True, text=True,
        ).stdout
        crates = {line.split()[0] for line in out.splitlines() if line.strip()}
        desktop = sorted(crates & DESKTOP_CRATES)
        if desktop:
            fail(f"{target}: desktop-only crates in the native library: {', '.join(desktop)}")
        else:
            ok(f"{target}: {len(crates)} crates, none of them the desktop's")


# --- ELF ----------------------------------------------------------------------


def elf_facts(data: bytes) -> tuple[int, list[int], list[str]]:
    """(e_machine, every PT_LOAD's p_align, DT_NEEDED names) of a 64-bit little-endian ELF."""
    if data[:4] != b"\x7fELF" or data[4] != 2 or data[5] != 1:
        raise ValueError("not a 64-bit little-endian ELF")
    machine = struct.unpack_from("<H", data, 0x12)[0]
    phoff = struct.unpack_from("<Q", data, 0x20)[0]
    phentsize, phnum = struct.unpack_from("<HH", data, 0x36)
    loads, dynamic = [], None
    for i in range(phnum):
        p_type, _, p_offset, p_vaddr, _, p_filesz, _, p_align = struct.unpack_from(
            "<IIQQQQQQ", data, phoff + i * phentsize)
        if p_type == 1:  # PT_LOAD
            loads.append((p_offset, p_vaddr, p_filesz, p_align))
        elif p_type == 2:  # PT_DYNAMIC
            dynamic = (p_offset, p_filesz)
    needed, strtab = [], None
    if dynamic:
        offset, size = dynamic
        entries = [struct.unpack_from("<qQ", data, offset + i) for i in range(0, size, 16)]
        for tag, value in entries:
            if tag == 5:  # DT_STRTAB, an address: to a file offset through its segment
                for p_offset, p_vaddr, p_filesz, _ in loads:
                    if p_vaddr <= value < p_vaddr + p_filesz:
                        strtab = value - p_vaddr + p_offset
        for tag, value in entries:
            if tag == 1 and strtab is not None:  # DT_NEEDED
                end = data.index(b"\0", strtab + value)
                needed.append(data[strtab + value:end].decode())
    return machine, [align for *_, align in loads], needed


def check_libraries(archive: zipfile.ZipFile, prefix: str, where: str,
                    wanted: set[str] = set(ABIS)) -> list[str]:
    """Check every lib/<abi>/*.so under `prefix`, for exactly the ABIs `wanted`; the ABIs found."""
    before = len(failures)
    libs: dict[str, set[str]] = {}
    for info in archive.infolist():
        name = info.filename
        if not name.startswith(prefix + "lib/") or name.endswith("/"):
            continue
        parts = name[len(prefix):].split("/")
        if len(parts) != 3 or not parts[2].endswith(".so"):
            fail(f"{where}: unexpected file in lib/: {name}")
            continue
        abi, lib = parts[1], parts[2]
        libs.setdefault(abi, set()).add(lib)
        if abi not in ABIS:
            continue
        machine, aligns, needed = elf_facts(archive.read(info))
        if machine != ABIS[abi]:
            fail(f"{name}: built for ELF machine {machine}, not {abi}")
        if not aligns or min(aligns) < PAGE:
            fail(f"{name}: LOAD segments aligned {[hex(a) for a in aligns]}, under 16 KB")
        if lib == "libanima_android.so" and not set(needed) <= SYSTEM_LIBS:
            fail(f"{name}: links {sorted(set(needed) - SYSTEM_LIBS)}, not part of Android")
    if set(libs) != wanted:
        fail(f"{where}: ABIs {sorted(libs)}, expected {sorted(wanted)}")
    for abi, found in sorted(libs.items()):
        if found != NATIVE_LIBS:
            fail(f"{where}: {abi} holds {sorted(found)}, expected {sorted(NATIVE_LIBS)}")
    if len(failures) == before:
        ok(f"{where}: {', '.join(sorted(libs))}; native libraries 16 KB aligned, linked to Android's only")
    return sorted(libs)


def zip_data_offset(path: Path, info: zipfile.ZipInfo) -> int:
    """Where an entry's bytes start: after its local header, whose extra field may differ."""
    with path.open("rb") as f:
        f.seek(info.header_offset)
        header = f.read(30)
        name_length, extra_length = struct.unpack_from("<HH", header, 26)
        return info.header_offset + 30 + name_length + extra_length


# --- the APK ------------------------------------------------------------------


def find_aapt2(given: str | None) -> str:
    if given:
        return given
    for root in (os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT"),
                 str(Path.home() / "android-sdk")):
        if not root:
            continue
        tools = sorted((Path(root) / "build-tools").glob("*/aapt2"),
                       key=lambda p: [int(n) for n in re.findall(r"\d+", p.parent.name)])
        if tools:
            return str(tools[-1])
    sys.exit("aapt2 not found: set ANDROID_HOME or pass --aapt2")


def components(tree: str) -> list[dict]:
    """The manifest's activities, aliases, services, receivers and providers, from `aapt2 dump xmltree`."""
    found, current, depth = [], None, -1
    for line in tree.splitlines():
        indent = len(line) - len(line.lstrip())
        text = line.strip()
        if text.startswith("E: "):
            if current is not None and indent <= depth:
                current = None
            tag = text[3:].split()[0]
            if tag in ("activity", "activity-alias", "service", "receiver", "provider") and current is None:
                current = {"tag": tag, "name": None, "exported": False, "permission": None}
                depth = indent
                found.append(current)
        elif text.startswith("A: ") and current is not None and indent == depth + 2:
            attribute = re.match(r'A: \S*?:(\w+)\(0x[0-9a-f]+\)=(?:"([^"]*)"|(\S+))', text)
            if not attribute:
                continue
            key, quoted, bare = attribute.groups()
            value = quoted if quoted is not None else bare
            if key == "name":
                current["name"] = value
            elif key == "exported":
                current["exported"] = value in ("true", "0xffffffff")
            elif key == "permission":
                current["permission"] = value
    return found


def check_apk(path: Path, release: bool, aapt2: str, version_name: str | None,
              version_code: int | None, summary: Path | None, abis: set[str]) -> None:
    where = path.name
    with zipfile.ZipFile(path) as archive:
        strays = [i.filename for i in archive.infolist()
                  if not i.filename.endswith("/") and not APK_ENTRIES.match(i.filename)]
        if strays:
            fail(f"{where}: files a build should not package: {strays[:10]}")
        found = check_libraries(archive, "", where, abis)
        before = len(failures)
        for info in archive.infolist():
            if info.filename.endswith(".so"):
                if info.compress_type != zipfile.ZIP_STORED:
                    fail(f"{info.filename}: compressed in the APK; Android maps it from there only stored")
                elif zip_data_offset(path, info) % PAGE:
                    fail(f"{info.filename}: starts at an offset not a multiple of 16 KB")
        if len(failures) == before:
            ok(f"{where}: native libraries stored at 16 KB offsets")

    badging = subprocess.run([aapt2, "dump", "badging", str(path)],
                             check=True, capture_output=True, text=True).stdout
    facts = dict(re.findall(r"(\w+)='([^']*)'", badging.split("\n", 1)[0]))
    min_sdk = re.search(r"^minSdkVersion:'(\d+)'", badging, re.M)
    target_sdk = re.search(r"^targetSdkVersion:'(\d+)'", badging, re.M)
    expected = {"name": PACKAGE}
    if version_name:
        expected["versionName"] = version_name
    if version_code is not None:
        expected["versionCode"] = str(version_code)
    for key, value in expected.items():
        if facts.get(key) != value:
            fail(f"{where}: {key} is {facts.get(key)!r}, expected {value!r}")
    if not min_sdk or int(min_sdk.group(1)) != MIN_SDK:
        fail(f"{where}: minSdk {min_sdk and min_sdk.group(1)}, expected {MIN_SDK}")
    if not target_sdk or int(target_sdk.group(1)) != TARGET_SDK:
        fail(f"{where}: targetSdk {target_sdk and target_sdk.group(1)}, expected {TARGET_SDK}")
    debuggable = "application-debuggable" in badging
    if release and debuggable:
        fail(f"{where}: a release build that is debuggable")

    permissions = set(re.findall(r"^uses-permission: name='([^']+)'", badging, re.M))
    if permissions != PERMISSIONS:
        extra, missing = sorted(permissions - PERMISSIONS), sorted(PERMISSIONS - permissions)
        fail(f"{where}: permissions differ from the allow list: added {extra}, gone {missing}")
    else:
        ok(f"{where}: {len(permissions)} permissions, the allow list's; no INTERNET")

    tree = subprocess.run([aapt2, "dump", "xmltree", "--file", "AndroidManifest.xml", str(path)],
                          check=True, capture_output=True, text=True).stdout
    exported = {c["name"]: c["permission"] for c in components(tree) if c["exported"]}
    if exported != (EXPORTED if release else EXPORTED | DEBUG_EXPORTED):
        fail(f"{where}: exported components differ: {json.dumps(exported, indent=1)}")
    else:
        ok(f"{where}: {len(exported)} exported components, each as expected")

    if summary:
        summary.write_text(json.dumps({
            "file": where,
            "size": path.stat().st_size,
            "package": facts.get("name"),
            "versionName": facts.get("versionName"),
            "versionCode": int(facts.get("versionCode", "0")),
            "minSdk": int(min_sdk.group(1)) if min_sdk else None,
            "targetSdk": int(target_sdk.group(1)) if target_sdk else None,
            "abis": found,
            "debuggable": debuggable,
            "permissions": sorted(permissions),
            "exported": exported,
        }, indent=2) + "\n")


def check_aab(path: Path) -> None:
    with zipfile.ZipFile(path) as archive:
        if "base/manifest/AndroidManifest.xml" not in archive.namelist():
            fail(f"{path.name}: no base module manifest; not an app bundle")
        check_libraries(archive, "base/", path.name)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="what", required=True)
    sub.add_parser("deps")
    apk = sub.add_parser("apk")
    apk.add_argument("path", type=Path)
    apk.add_argument("--release", action="store_true")
    apk.add_argument("--aapt2")
    apk.add_argument("--version-name")
    apk.add_argument("--version-code", type=int)
    apk.add_argument("--summary", type=Path)
    apk.add_argument("--abis", default=",".join(ABIS),
                     help="the ABIs the APK must hold, of " + ", ".join(ABIS))
    aab = sub.add_parser("aab")
    aab.add_argument("path", type=Path)
    args = parser.parse_args()

    if args.what == "deps":
        check_deps()
    elif args.what == "apk":
        abis = set(args.abis.split(","))
        if not abis <= set(ABIS):
            parser.error(f"--abis: {sorted(abis - set(ABIS))} not of {sorted(ABIS)}")
        check_apk(args.path, args.release, find_aapt2(args.aapt2), args.version_name,
                  args.version_code, args.summary, abis)
    else:
        check_aab(args.path)
    if failures:
        sys.exit(f"{len(failures)} check(s) failed")


if __name__ == "__main__":
    main()
