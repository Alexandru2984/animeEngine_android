#!/usr/bin/env python3
"""Check a tag, and the app's version, before an Android release is built.

    scripts/android-release-check.py android-v0.1.0-alpha.1
    scripts/android-release-check.py            # no tag: a dry run

With a tag, checked out at it with full history (android-release.yml):

- the tag is android-vMAJOR.MINOR.PATCH, or with -alpha.N, -beta.N or
  -rc.N after it, never a desktop v* tag;
- it names the commit checked out, and that commit is on origin/main;
- android/app/build.gradle.kts gives versionName the tag's version, and a
  versionCode above that of every android-v tag before it, whose version
  names differ from this one.

Without one, only the build file: a versionName of that form and a
positive versionCode. Prints version_name=... and version_code=... for
$GITHUB_OUTPUT; says what is wrong, and exits 1, otherwise.
"""
import re
import subprocess
import sys

BUILD_FILE = "android/app/build.gradle.kts"
VERSION = r"(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(-(alpha|beta|rc)\.(0|[1-9]\d*))?"
TAG = re.compile(rf"^android-v(?P<version>{VERSION})$")


def git(*args: str) -> str:
    return subprocess.run(["git", *args], check=True, capture_output=True, text=True).stdout.strip()


def versions(build_file: str) -> tuple[str, int]:
    name = re.search(r'^\s*versionName = "([^"]+)"', build_file, re.M)
    code = re.search(r"^\s*versionCode = (\d+)", build_file, re.M)
    if not name or not code:
        raise ValueError(f"{BUILD_FILE} has no versionName or versionCode")
    return name.group(1), int(code.group(1))


def main() -> int:
    tag = sys.argv[1] if len(sys.argv) > 1 and sys.argv[1] else None
    errors = []
    with open(BUILD_FILE, encoding="utf-8") as f:
        name, code = versions(f.read())
    if not re.fullmatch(VERSION, name):
        errors.append(f"versionName {name!r} is not MAJOR.MINOR.PATCH[-alpha|beta|rc.N]")
    if code < 1:
        errors.append(f"versionCode {code} is not positive")

    if tag:
        match = TAG.match(tag)
        if not match:
            errors.append(f"tag {tag!r} is not android-vMAJOR.MINOR.PATCH[-alpha|beta|rc.N]")
        elif match["version"] != name:
            errors.append(f"tag {tag} is version {match['version']}, {BUILD_FILE} says {name}")
        head = git("rev-parse", "HEAD")
        if git("rev-parse", f"{tag}^{{commit}}") != head:
            errors.append(f"tag {tag} does not name the commit checked out ({head})")
        if subprocess.run(["git", "merge-base", "--is-ancestor", head, "origin/main"]).returncode:
            errors.append(f"{head} is not on origin/main")
        for earlier in git("tag", "--list", "android-v*", "--merged", head).split():
            if earlier == tag:
                continue
            try:
                earlier_name, earlier_code = versions(git("show", f"{earlier}:{BUILD_FILE}"))
            except (subprocess.CalledProcessError, ValueError):
                continue
            if earlier_code >= code:
                errors.append(f"versionCode {code} is not above {earlier}'s {earlier_code}")
            if earlier_name == name:
                errors.append(f"versionName {name} was released already as {earlier}")

    for error in errors:
        print(f"error: {error}", file=sys.stderr)
    if errors:
        return 1
    print(f"version_name={name}")
    print(f"version_code={code}")
    print(f"{'tag ' + tag if tag else 'dry run'}: version {name}, code {code}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
