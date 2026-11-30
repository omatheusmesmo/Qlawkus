#!/usr/bin/env bash
# Rasterises the favicon into the bot avatar sizes (512, 256 and 128 px) in site/public/images/brand/ and copies
# the 512 px avatar to the client classpath, where the chat adapters and the native image read it. Renders each
# size from the SVG, not by scaling one raster. Usage: scripts/brand-avatars.sh (rsvg-convert, or ImageMagick).
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source_svg="$root/site/public/favicon.svg"
out="$root/site/public/images/brand"
classpath_avatar="$root/client/runtime/src/main/resources/META-INF/qlawkus/qlawkus-avatar.png"

if command -v rsvg-convert >/dev/null 2>&1; then
  render() { rsvg-convert -w "$1" -h "$1" "$source_svg" -o "$2"; }
elif command -v magick >/dev/null 2>&1; then
  render() { magick -background none -density 1200 "$source_svg" -resize "$1x$1" "$2"; }
else
  echo "brand-avatars: needs rsvg-convert or ImageMagick (magick) on the PATH" >&2
  exit 1
fi

mkdir -p "$out"
render 512 "$out/qlawkus-avatar.png"
render 256 "$out/qlawkus-avatar-256.png"
render 128 "$out/qlawkus-avatar-128.png"
cp "$out/qlawkus-avatar.png" "$classpath_avatar"
echo "brand-avatars: wrote 512, 256 and 128 px avatars to ${out#"$root"/} and the classpath copy"
