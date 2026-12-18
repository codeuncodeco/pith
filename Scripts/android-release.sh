#!/bin/sh
# Builds a signed Android release APK into dist/.
#
# The key is a PKCS12 keystore outside the repo (default ~/.pith-signing/pith-android.p12);
# its password is read from the macOS Keychain item "pith-android-release".
# Back both up: without them, people who installed from GitHub can't get updates.
set -eu
cd "$(dirname "$0")/.."

STORE="${PITH_RELEASE_STORE_FILE:-$HOME/.pith-signing/pith-android.p12}"
[ -f "$STORE" ] || { echo "No release key at $STORE" >&2; exit 1; }
PITH_RELEASE_STORE_PASSWORD="$(security find-generic-password -s pith-android-release -w)"
export PITH_RELEASE_STORE_FILE="$STORE" PITH_RELEASE_STORE_PASSWORD
export JAVA_HOME="${JAVA_HOME:-/Library/Java/JavaVirtualMachines/jdk-17.jdk/Contents/Home}"

VERSION="$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' android/app/build.gradle.kts)"
(cd android && ./gradlew --console=plain -q --no-configuration-cache clean :app:assembleRelease)

OUT="dist/Pith-$VERSION-android.apk"
mkdir -p dist
cp android/app/build/outputs/apk/release/app-release.apk "$OUT"
APKSIGNER="$(ls -d "${ANDROID_HOME:-$HOME/Library/Android/sdk}"/build-tools/* | sort -V | tail -1)/apksigner"
"$APKSIGNER" verify --print-certs "$OUT" | grep -E "SHA-256|DN"
shasum -a 256 "$OUT"
