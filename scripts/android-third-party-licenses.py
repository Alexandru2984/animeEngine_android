#!/usr/bin/env python3
"""Write android/app/src/main/assets/THIRD-PARTY-LICENSES.txt: the licences
of what the Android app is built with, which it shows (Settings -> About).

The Rust crates its native library links on both Android ABIs — what
`cargo tree -p anima-android` resolves, normal dependencies only — with
their texts and copyright notices, grouped as
scripts/third-party-licenses.py groups the desktop's; then the AndroidX,
Kotlin and other Maven libraries in the release build, each from a
group known to publish under Apache-2.0. A library from any other group
fails the run, so a new one is looked at before it ships.

    scripts/android-third-party-licenses.py            # write it
    scripts/android-third-party-licenses.py --check    # exit 1 if out of date

Needs the crates' sources on disk (`cargo fetch`), the Android SDK for
Gradle, and the standard library only.
"""
import importlib.util
import json
import re
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
OUT = REPO / "android" / "app" / "src" / "main" / "assets" / "THIRD-PARTY-LICENSES.txt"
TARGETS = ["aarch64-linux-android", "x86_64-linux-android"]
# The app's own code: under LICENSE, which heads the file.
OWN = {"anima-android", "anima_engine"}
# Maven groups whose artifacts here are all Apache-2.0, checked by hand.
APACHE_GROUPS = re.compile(
    r"^(androidx\..+|org\.jetbrains\.kotlinx?|org\.jetbrains|org\.jspecify"
    r"|com\.google\.guava|com\.squareup\.okio)$"
)

# Loaded from its file (the name has dashes), leaving no __pycache__ beside it.
sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location("desktop", REPO / "scripts" / "third-party-licenses.py")
desktop = importlib.util.module_from_spec(spec)
spec.loader.exec_module(desktop)
RULE = desktop.RULE


def shipped(target: str) -> list[dict]:
    """The packages the native library links for `target`, the app's own aside."""
    tree = subprocess.run(
        ["cargo", "tree", "--locked", "-p", "anima-android", "--target", target,
         "-e", "normal", "--prefix", "none", "-f", "{p}"],
        cwd=REPO, capture_output=True, text=True, check=True).stdout
    wanted = set()
    for line in tree.splitlines():
        # "name vX.Y.Z", then a path or "(*)" for one listed before.
        name, version = (line.split(" ") + [""])[:2]
        if name and name not in OWN:
            wanted.add((name, version.removeprefix("v")))
    meta = json.loads(subprocess.run(
        ["cargo", "metadata", "--locked", "--format-version", "1", "--filter-platform", target],
        cwd=REPO, capture_output=True, text=True, check=True).stdout)
    packages = {(p["name"], p["version"]): p for p in meta["packages"]}
    missing = wanted - packages.keys()
    if missing:
        sys.exit(f"not in cargo metadata: {sorted(missing)}")
    return [packages[k] for k in sorted(wanted)]


def maven() -> list[str]:
    """The release build's Maven libraries, as group:artifact version."""
    out = subprocess.run(
        ["./gradlew", "-q", ":app:dependencies", "--configuration", "releaseRuntimeClasspath"],
        cwd=REPO / "android", capture_output=True, text=True, check=True).stdout
    resolved = {}
    for line in out.splitlines():
        # "group:artifact:1.0 -> 1.2": the version resolved is the last.
        m = re.search(r"([\w.-]+):([\w.-]+):(\d[\w.-]*)(?: -> (\d[\w.-]*))?", line)
        if m:
            resolved[(m[1], m[2])] = m[4] or m[3]
    others = sorted(f"{g}:{a}" for g, a in resolved if not APACHE_GROUPS.match(g))
    if others:
        sys.exit("libraries from a group not known to be Apache-2.0: " + ", ".join(others))
    return [f"{g}:{a} {v} (Apache-2.0)" for (g, a), v in sorted(resolved.items())]


def sections(text: str) -> tuple[str, list[tuple[str, str]]]:
    """The head, and each (labels, licence text), of what `desktop.build` wrote."""
    parts = text.split(f"{RULE}\n")
    head, rest = parts[0], parts[1:]
    return head, [(rest[i], rest[i + 1]) for i in range(0, len(rest), 2)]


def build() -> str:
    desktop.TARGETS = TARGETS
    desktop.shipped = shipped
    crates = {(p["name"], p["version"]) for t in TARGETS for p in shipped(t)}
    _, groups = sections(desktop.build())
    # The Maven libraries go with the shared Apache-2.0 terms: the section
    # whose text is those terms alone, the one most crates are named in.
    apache = max(
        (i for i, (_, body) in enumerate(groups)
         if body.strip().startswith("Apache License") and body.strip().endswith(desktop.END_OF_TERMS)),
        key=lambda i: groups[i][0].count("\n"))
    labels, body = groups[apache]
    groups[apache] = (labels + "\n".join(maven()) + "\n", body)
    licence = (REPO / "LICENSE").read_text(encoding="utf-8").strip()
    head = f"""Third-party software in animaEngine for Android
================================================

animaEngine is under the MIT licence:

{licence}

The app is built with the {len(crates)} open-source Rust crates and the
AndroidX, Kotlin and other libraries below. Their licence texts and
copyright notices follow: one section per distinct text, headed by what
it comes with, the licence each is offered under and, where the text is
the standard MIT or Apache-2.0 one shared by many, each crate's own
copyright lines. A crate offered under MIT or another licence ("MIT OR
Apache-2.0") is used here under MIT.

Each crate's source is at https://crates.io/crates/NAME/VERSION — for the
MPL-2.0 ones, that is where their Source Code Form is available.

Written by scripts/android-third-party-licenses.py from Cargo.lock and
the Gradle build.
"""
    body = "".join(f"{RULE}\n{labels}{RULE}\n{text}" for labels, text in groups)
    return f"{head}\n{body}".rstrip() + "\n"


def main() -> int:
    text = build()
    if "--check" in sys.argv[1:]:
        if not OUT.exists() or OUT.read_text(encoding="utf-8") != text:
            print(f"{OUT.relative_to(REPO)} is out of date: run scripts/android-third-party-licenses.py",
                  file=sys.stderr)
            return 1
        return 0
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(text, encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
