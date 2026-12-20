#!/usr/bin/env bash
# The APK for the website: the release build for 64-bit ARM phones only
# (arm64-v8a, about half the size of both ABIs), checked, signed with the
# owner's key, with its SHA-256 sum beside it.
#
#   scripts/android-site-apk.sh [KEYSTORE] [ALIAS]
#
# KEYSTORE defaults to ~/keys/animaengine-upload.jks and ALIAS to upload
# (docs/android/release.md). apksigner asks for the keystore's password;
# nothing here stores it. Writes build/site/animaengine-VERSION-arm64-v8a.apk
# and its .sha256, and prints the signing certificate's SHA-256, for the
# download page (docs/android/site-download.md).
#
# The Gradle build's release APK is left holding arm64-v8a alone: build
# again without -Panima.abis for both.
set -euo pipefail
cd "$(dirname "$0")/.."

keystore=${1:-$HOME/keys/animaengine-upload.jks}
alias=${2:-upload}
if [ ! -f "$keystore" ]; then
  echo "No keystore at $keystore" >&2
  exit 1
fi

sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}
tools=$(ls -d "$sdk"/build-tools/*/ 2>/dev/null | sort -V | tail -1)
apksigner=${tools}apksigner
if [ ! -x "$apksigner" ]; then
  echo "No apksigner under $sdk/build-tools" >&2
  exit 1
fi

version=$(sed -n 's/^ *versionName = "\([^"]*\)".*/\1/p' android/app/build.gradle.kts)
(cd android && ./gradlew -q -Panima.abis=arm64-v8a assembleRelease)
unsigned=android/app/build/outputs/apk/release/app-release-unsigned.apk
python3 scripts/android-verify.py apk "$unsigned" --release --abis arm64-v8a --version-name "$version"

mkdir -p build/site
name=animaengine-$version-arm64-v8a.apk
apk=build/site/$name
rm -f "$apk" "$apk.sha256"
# No v4 signature: its .idsig file is for streamed installs through adb only.
"$apksigner" sign --ks "$keystore" --ks-key-alias "$alias" --v4-signing-enabled false \
  --out "$apk" "$unsigned"
"$apksigner" verify --min-sdk-version 26 "$apk"
python3 scripts/android-verify.py apk "$apk" --release --abis arm64-v8a --version-name "$version"

# A file of the site may be at most 25 MB (Cloudflare Pages).
size=$(stat -c %s "$apk")
if [ "$size" -ge 25000000 ]; then
  echo "$name is $size bytes: over the site's 25 MB a file" >&2
  exit 1
fi
(cd build/site && sha256sum "$name" > "$name.sha256")

echo
echo "File:    $apk ($size bytes)"
echo "SHA-256: $(cut -d' ' -f1 "$apk.sha256")"
echo "Signing certificate SHA-256:"
# "Signer #1 certificate ..." or "V3.0 Signer: certificate ...", by version.
"$apksigner" verify --print-certs "$apk" | sed -n 's/^.*[Ss]igner.* certificate SHA-256 digest: /  /p' | sort -u
