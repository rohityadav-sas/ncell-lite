#!/usr/bin/env bash
# Build full-colour launcher icons from a 1024x1024 PNG.
# Linux port of png-icon.ps1. Needs python3 and ImageMagick.
set -Eeuo pipefail

SOURCE=''
RES=''
BACKGROUND='#FFFFFF'

# shellcheck source=android-project.sh
source "$(dirname -- "${BASH_SOURCE[0]}")/android-project.sh"

while (($#)); do
    case $1 in
        --source) require_arg "$@"; SOURCE=$2; shift ;;
        --source=*) SOURCE=${1#*=} ;;
        --res) require_arg "$@"; RES=$2; shift ;;
        --res=*) RES=${1#*=} ;;
        --background) require_arg "$@"; BACKGROUND=$2; shift ;;
        --background=*) BACKGROUND=${1#*=} ;;
        -h | --help)
            echo 'Usage: scripts/png-icon.sh --source FILE.png --res DIR [--background COLOR]'
            exit 0
            ;;
        *) usage_error "Unknown option: $1 (see --help)." ;;
    esac
    shift
done

[[ -n $SOURCE ]] || usage_error '--source is required.'
[[ -n $RES ]] || usage_error '--res is required.'
[[ -f $SOURCE ]] || usage_error "Icon file not found: $SOURCE"

if [[ ! $BACKGROUND =~ ^#([0-9a-fA-F]{3}|[0-9a-fA-F]{6})$ ]]; then
    usage_error 'PNG background must be an opaque #RGB or #RRGGBB color.'
fi

command -v python3 >/dev/null 2>&1 || usage_error 'python3 is required. Install it with: sudo dnf install python3'

if command -v magick >/dev/null 2>&1; then
    IM=(magick)
    IM_IDENTIFY=(magick identify)
elif command -v convert >/dev/null 2>&1 && command -v identify >/dev/null 2>&1; then
    IM=(convert)
    IM_IDENTIFY=(identify)
else
    usage_error 'ImageMagick is required for PNG icons. Install it with: sudo dnf install ImageMagick'
fi

# Validate the file itself: signature, exact size, and no APNG animation chunk.
python3 - "$SOURCE" <<'PY'
import struct
import sys

path = sys.argv[1]


def fail(message):
    print(f"[ERROR] {message}", file=sys.stderr)
    sys.exit(1)


with open(path, "rb") as handle:
    data = handle.read()

if data[:8] != b"\x89PNG\r\n\x1a\n":
    fail("The file is not a real PNG. Export it as PNG; renaming another format is not enough.")
if len(data) < 33 or data[12:16] != b"IHDR":
    fail("Cannot decode this PNG. Re-export a standard, non-animated 1024x1024 PNG.")
width, height = struct.unpack(">II", data[16:24])
if width != 1024 or height != 1024:
    fail(f"PNG must be exactly 1024x1024 pixels; received {width}x{height}. "
         "Export a square 1024x1024 image. See README.md.")

# APNG is not supported. Walk the chunk headers instead of scanning pixel bytes.
offset = 8
while offset + 12 <= len(data):
    length = struct.unpack(">I", data[offset:offset + 4])[0]
    kind = data[offset + 4:offset + 8]
    if kind == b"acTL":
        fail("Animated PNG is unsupported. Export a single still 1024x1024 PNG.")
    offset += 12 + length
    if kind == b"IEND":
        break
PY

# Make sure ImageMagick can actually decode it (first frame only).
if ! "${IM_IDENTIFY[@]}" "${SOURCE}[0]" >/dev/null 2>&1; then
    usage_error 'Cannot decode this PNG. Re-export a standard, non-animated 1024x1024 PNG.'
fi

# save_icon RELATIVE_PATH SIZE OPAQUE(0|1)
save_icon() {
    local relative=$1 size=$2 opaque=$3
    local destination=$RES/$relative
    # Keep the full artwork inside the adaptive icon's safe circle (44/108 of the canvas).
    local side=$(((size * 88 + 108) / 216))
    mkdir -p "$(dirname "$destination")"
    if [[ $opaque == 1 ]]; then
        "${IM[@]}" "${SOURCE}[0]" -filter Lanczos -resize "${side}x${side}!" \
            -background "$BACKGROUND" -gravity center -extent "${size}x${size}" -flatten \
            "PNG32:$destination"
    else
        "${IM[@]}" "${SOURCE}[0]" -filter Lanczos -resize "${side}x${side}!" \
            -background none -gravity center -extent "${size}x${size}" \
            "PNG32:$destination"
    fi
}

save_icon 'drawable-nodpi/ic_launcher_image.png' 432 0
save_icon 'mipmap-mdpi/ic_launcher.png' 48 1
save_icon 'mipmap-hdpi/ic_launcher.png' 72 1
save_icon 'mipmap-xhdpi/ic_launcher.png' 96 1
save_icon 'mipmap-xxhdpi/ic_launcher.png' 144 1
save_icon 'mipmap-xxxhdpi/ic_launcher.png' 192 1

write_res_file() {
    local destination=$RES/$1
    mkdir -p "$(dirname "$destination")"
    printf '%s\n' "$2" >"$destination"
}

NS='xmlns:android="http://schemas.android.com/apk/res/android"'
write_res_file 'drawable/ic_launcher_foreground.xml' \
    "<bitmap $NS android:src=\"@drawable/ic_launcher_image\" android:gravity=\"fill\" android:filter=\"true\" />"
write_res_file 'drawable/ic_launcher_background.xml' \
    "<shape $NS android:shape=\"rectangle\"><solid android:color=\"$BACKGROUND\" /></shape>"
write_res_file 'mipmap-anydpi-v26/ic_launcher.xml' \
    "<adaptive-icon $NS><background android:drawable=\"@drawable/ic_launcher_background\"/><foreground android:drawable=\"@drawable/ic_launcher_foreground\"/></adaptive-icon>"

# PNG stays full-colour: drop the SVG-only themed/vector launcher resources.
rm -f "$RES/mipmap-anydpi/ic_launcher.xml" "$RES/mipmap-anydpi-v33/ic_launcher.xml"

echo '[OK] Full-color PNG launcher icons generated. No custom monochrome layer.'
