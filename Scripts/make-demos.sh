#!/bin/sh
# Records the demos and encodes them:
#   site/media/<name>-<light|dark>.mp4 and a .webp poster, for the website
#   docs/demos/<name>-<light|dark>.gif, for the README
# Needs the screen unlocked (windows are captured), and ffmpeg and cwebp.
#   Scripts/make-demos.sh            record, then encode
#   Scripts/make-demos.sh --encode   encode the last recording again
set -eu
cd "$(dirname "$0")/.."
FRAMES="${TMPDIR:-/tmp}/pith-demo-frames"
DEMOS="code lines columns find"

if [ "${1:-}" != "--encode" ]; then
  swift build -c release -Xswiftc -enable-testing --product EditorChecks
  rm -rf "$FRAMES"
  .build/release/EditorChecks --demos "$FRAMES"
fi

mkdir -p site/media docs/demos
for name in $DEMOS; do
  for scheme in light dark; do
    dir="$FRAMES/$name-$scheme"
    # Window corners are transparent; fill them with the colour behind them.
    if [ $scheme = light ]; then site=F5F4F0; github=FFFFFF; else site=0F1012; github=0D1117; fi
    flat() { echo "color=c=0x$1:s=1520x952[bg];[bg][0:v]overlay=shortest=1,format=rgb24"; }

    # Web: H.264, the size of the window on a Retina screen. Constant 30 fps
    # so every browser seeks and loops it cleanly.
    ffmpeg -loglevel error -y -f concat -safe 0 -i "$dir/frames.txt" \
      -filter_complex "$(flat $site),fps=30,format=yuv420p" \
      -c:v libx264 -preset veryslow -tune animation -crf 20 -movflags +faststart -an \
      "site/media/$name-$scheme.mp4"

    # Posters show the finished result, for reduced motion, no JavaScript and before playing.
    last=$(ls "$dir"/*.png | tail -1)
    ffmpeg -loglevel error -y -i "$last" -filter_complex "$(flat $site)" -frames:v 1 "$FRAMES/poster.png"
    cwebp -quiet -q 86 "$FRAMES/poster.png" -o "site/media/$name-$scheme.webp"

    # README: GIF at 1.25x, which GitHub shows sharply at its 880 px column.
    ffmpeg -loglevel error -y -f concat -safe 0 -i "$dir/frames.txt" \
      -filter_complex "$(flat $github),fps=20,scale=950:-1:flags=lanczos,split[a][b];[a]palettegen=max_colors=128:stats_mode=diff[p];[b][p]paletteuse=dither=none:diff_mode=rectangle" \
      "docs/demos/$name-$scheme.gif"
  done
done
ls -l site/media docs/demos | awk 'NF > 5 { printf "%7.0f KB  %s\n", $5 / 1024, $9 }'
