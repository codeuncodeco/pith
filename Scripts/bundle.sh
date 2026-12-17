#!/bin/sh
# Builds dist/Pith.app. Needs only the Command Line Tools.
#
#   Scripts/bundle.sh            universal (Apple silicon and Intel)
#   Scripts/bundle.sh --native   this Mac's architecture only, faster
#
# Set SIGN_IDENTITY to a "Developer ID Application" identity for a release;
# without it the app is signed ad hoc, which is enough to run it locally.
set -eu
cd "$(dirname "$0")/.."

NAME="Pith"
BUNDLE_ID="com.codeuncode.pith"
VERSION="$(cat VERSION)"
APP="dist/$NAME.app"

if [ "${1:-}" = "--native" ]; then ARCHS="$(uname -m)"; else ARCHS="arm64 x86_64"; fi

BINARIES=""
TOOLS=""
for arch in $ARCHS; do
  # --disable-sandbox lets this run inside Homebrew's own build sandbox.
  for product in Pith PithTool; do
    swift build -c release --product "$product" --disable-sandbox \
      --triple "$arch-apple-macosx14.0" --scratch-path ".build/$arch"
  done
  BINARIES="$BINARIES .build/$arch/release/Pith"
  TOOLS="$TOOLS .build/$arch/release/PithTool"
done

rm -rf "$APP"
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources" "$APP/Contents/Helpers"
# shellcheck disable=SC2086
lipo -create $BINARIES -output "$APP/Contents/MacOS/$NAME"
# shellcheck disable=SC2086
lipo -create $TOOLS -output "$APP/Contents/Helpers/pith"
strip -x "$APP/Contents/MacOS/$NAME" "$APP/Contents/Helpers/pith"
cp Resources/AppIcon.icns "$APP/Contents/Resources/"
cat LICENSE NOTICE > "$APP/Contents/Resources/NOTICE.txt"
sed -e "s/@NAME@/$NAME/g" -e "s/@BUNDLE_ID@/$BUNDLE_ID/g" -e "s/@VERSION@/$VERSION/g" \
  Resources/Info.plist > "$APP/Contents/Info.plist"
plutil -lint -s "$APP/Contents/Info.plist"

if [ -n "${SIGN_IDENTITY:-}" ]; then
  codesign --force --options runtime --timestamp --sign "$SIGN_IDENTITY" "$APP/Contents/Helpers/pith"
  codesign --force --options runtime --timestamp --sign "$SIGN_IDENTITY" "$APP"
else
  codesign --force --sign - "$APP/Contents/Helpers/pith"
  codesign --force --sign - "$APP"
fi
echo "Built $APP ($VERSION, $ARCHS)"
