#!/bin/sh
# Builds dist/Notepad.app. Needs only the Command Line Tools.
#
#   Scripts/bundle.sh            universal (Apple silicon and Intel)
#   Scripts/bundle.sh --native   this Mac's architecture only, faster
#
# Set SIGN_IDENTITY to a "Developer ID Application" identity for a release;
# without it the app is signed ad hoc, which is enough to run it locally.
set -eu
cd "$(dirname "$0")/.."

NAME="Notepad"
BUNDLE_ID="com.codeuncode.notepad"
VERSION="$(cat VERSION)"
APP="dist/$NAME.app"

if [ "${1:-}" = "--native" ]; then ARCHS="$(uname -m)"; else ARCHS="arm64 x86_64"; fi

BINARIES=""
for arch in $ARCHS; do
  # --disable-sandbox lets this run inside Homebrew's own build sandbox.
  swift build -c release --product Notepad --disable-sandbox \
    --triple "$arch-apple-macosx14.0" --scratch-path ".build/$arch"
  BINARIES="$BINARIES .build/$arch/release/Notepad"
done

rm -rf "$APP"
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources"
# shellcheck disable=SC2086
lipo -create $BINARIES -output "$APP/Contents/MacOS/$NAME"
strip -x "$APP/Contents/MacOS/$NAME"
cp Resources/AppIcon.icns "$APP/Contents/Resources/"
cat LICENSE NOTICE > "$APP/Contents/Resources/NOTICE.txt"
sed -e "s/@NAME@/$NAME/g" -e "s/@BUNDLE_ID@/$BUNDLE_ID/g" -e "s/@VERSION@/$VERSION/g" \
  Resources/Info.plist > "$APP/Contents/Info.plist"
plutil -lint -s "$APP/Contents/Info.plist"

if [ -n "${SIGN_IDENTITY:-}" ]; then
  codesign --force --options runtime --timestamp --sign "$SIGN_IDENTITY" "$APP"
else
  codesign --force --sign - "$APP"
fi
echo "Built $APP ($VERSION, $ARCHS)"
