#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/.."
out=app/src/main/res/drawable-nodpi
mkdir -p "$out"
for f in design/icons/*.svg; do
    name=$(basename "$f" .svg | tr '-' '_')
    size=240
    if [[ $name == app_icon || $name == app_mark ]]; then size=512; fi
    rsvg-convert -w "$size" -h "$size" "$f" -o "$out/$name.png"
done
rsvg-convert design/banner.svg -o "$out/banner.png"
