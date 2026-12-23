#!/usr/bin/env bash
# Generate Android launcher icons from assets/icon/icon.svg or icon.png.
# Linux port of update-icon.ps1. Needs python3 (SVG) and, for PNG icons,
# ImageMagick (see png-icon.sh).
set -Eeuo pipefail

SOURCE=''
BACKGROUND='#652D86'
MODULE=''

usage() {
    cat <<'USAGE'
Usage: scripts/update-icon.sh [--source FILE] [--background COLOR] [--module MODULE]

  --source FILE       Icon to use (.svg or .png). Default: assets/icon/icon.svg
                      or icon.png; asks which one when both exist.
  --background COLOR  Launcher background as #RGB or #RRGGBB (default #FFFFFF).
  --module MODULE     Android application module (auto-detected by default).
USAGE
}

# shellcheck source=android-project.sh
source "$(dirname -- "${BASH_SOURCE[0]}")/android-project.sh"

while (($#)); do
    case $1 in
        --source) require_arg "$@"; SOURCE=$2; shift ;;
        --source=*) SOURCE=${1#*=} ;;
        --background) require_arg "$@"; BACKGROUND=$2; shift ;;
        --background=*) BACKGROUND=${1#*=} ;;
        --module) require_arg "$@"; MODULE=$2; shift ;;
        --module=*) MODULE=${1#*=} ;;
        -h | --help) usage; exit 0 ;;
        *) usage_error "Unknown option: $1 (see --help)." ;;
    esac
    shift
done

find_android_module "$MODULE"
RES=$MODULE_PATH/src/main/res

if [[ -z $SOURCE ]]; then
    candidates=()
    for name in icon.svg icon.png; do
        [[ -f $PROJECT_ROOT/assets/icon/$name ]] && candidates+=("$PROJECT_ROOT/assets/icon/$name")
    done
    if ((${#candidates[@]} == 0)); then
        usage_error 'Add assets/icon/icon.svg or a 1024x1024 icon.png. See README.md.'
    elif ((${#candidates[@]} > 1)); then
        if [[ -n ${CI:-} || ! -t 0 ]]; then
            usage_error 'Both icons exist. Specify --source assets/icon/icon.png (update-icon.sh) or --icon-source assets/icon/icon.png (apk.sh).'
        fi
        echo 'Both icon files are available. Choose one for this build:'
        echo '  1. SVG (icon.svg)'
        echo '  2. PNG (icon.png)'
        echo '  Q. Cancel'
        while true; do
            read -r -p 'Choose 1 or 2: ' choice
            choice=$(trim "$choice" | tr '[:upper:]' '[:lower:]')
            case $choice in
                '' | q) echo '[CANCELLED] No icon files changed.'; exit 1 ;;
                1 | svg) SOURCE=$PROJECT_ROOT/assets/icon/icon.svg; break ;;
                2 | png) SOURCE=$PROJECT_ROOT/assets/icon/icon.png; break ;;
                *) echo 'Please enter 1 for SVG, 2 for PNG, or Q to cancel.' ;;
            esac
        done
    else
        SOURCE=${candidates[0]}
    fi
elif [[ $SOURCE != /* ]]; then
    SOURCE=$PROJECT_ROOT/$SOURCE
fi

[[ -f $SOURCE ]] || usage_error "Icon file not found: $SOURCE"

ext=$(printf '%s' "${SOURCE##*.}" | tr '[:upper:]' '[:lower:]')
case $ext in
    png)
        bash "$SCRIPT_DIR/png-icon.sh" --source "$SOURCE" --res "$RES" --background "$BACKGROUND"
        exit 0
        ;;
    svg) ;;
    *) usage_error 'Only .svg and .png icons are supported. See README.md.' ;;
esac

command -v python3 >/dev/null 2>&1 || usage_error 'python3 is required to convert SVG icons. Install it with: sudo dnf install python3'

python3 - "$SOURCE" "$RES" "$BACKGROUND" <<'PY'
import os
import re
import sys
import xml.etree.ElementTree as ET
from xml.sax.saxutils import escape as _escape

src, res, background = sys.argv[1:4]


def fail(message):
    print(f"[ERROR] {message}", file=sys.stderr)
    sys.exit(1)


def esc(value):
    return _escape(value, {'"': "&quot;", "'": "&apos;"})


def color(value):
    if value == "none":
        return "#00000000"
    if re.fullmatch(r"#[0-9a-fA-F]{3}", value):
        return "#" + "".join(c * 2 for c in value[1:])
    if re.fullmatch(r"#[0-9a-fA-F]{6}", value):
        return value
    fail(f"Use SVG colors as #RGB, #RRGGBB or none; received '{value}'.")


def local(tag):
    return tag.rsplit("}", 1)[-1]


with open(src, "rb") as handle:
    raw = handle.read()

# Reject DTDs / entity declarations instead of expanding them.
if re.search(rb"<!(DOCTYPE|ENTITY)", raw, re.IGNORECASE):
    fail("SVG files with DOCTYPE or ENTITY declarations are not supported.")
try:
    root = ET.fromstring(raw)
except ET.ParseError as error:
    fail(f"Cannot parse the SVG: {error}")

if local(root.tag) != "svg":
    fail("The source must be an SVG.")

view_box = re.split(r"[,\s]+", root.get("viewBox", "").strip())
if len(view_box) != 4:
    fail('Provide viewBox="0 0 width height".')
try:
    numbers = [float(v) for v in view_box]
except ValueError:
    fail('Provide viewBox="0 0 width height" using numbers.')
if numbers[0] != 0 or numbers[1] != 0 or numbers[2] <= 0 or numbers[3] <= 0:
    fail("Use a positive viewBox starting at 0 0.")

allowed = {
    "xmlns", "viewBox", "width", "height", "fill", "stroke", "stroke-width",
    "stroke-linecap", "stroke-linejoin", "d",
}
# Reject unsupported SVG features instead of silently producing a different icon.
for element in root.iter():
    if local(element.tag) not in ("svg", "path"):
        fail("Only path-based SVGs are supported. Convert shapes/text to paths and flatten groups first.")
    for attribute in element.attrib:
        if attribute not in allowed:
            fail(f"Unsupported SVG attribute '{attribute}'. Flatten styles and transforms first.")

paths = list(root)
if not paths:
    fail("The SVG needs at least one path.")

defaults = [
    ("fill", "#000000"),
    ("stroke", "none"),
    ("stroke-width", "1"),
    ("stroke-linecap", "butt"),
    ("stroke-linejoin", "miter"),
]
body = ""
for path in paths:
    values = {}
    for name, fallback in defaults:
        if path.get(name) is not None:
            values[name] = path.get(name)
        elif root.get(name) is not None:
            values[name] = root.get(name)
        else:
            values[name] = fallback
    data = path.get("d")
    if not data:
        fail("Each path needs path data (d).")
    body += (
        '<path android:pathData="%s" android:fillColor="%s" android:strokeColor="%s" '
        'android:strokeWidth="%s" android:strokeLineCap="%s" android:strokeLineJoin="%s" />\n'
        % (
            esc(data),
            color(values["fill"]),
            color(values["stroke"]),
            esc(values["stroke-width"]),
            esc(values["stroke-linecap"]),
            esc(values["stroke-linejoin"]),
        )
    )

# Adaptive icon visible area is 72dp inside 108dp canvas; match original Ncell 61.1% ratio (44.0dp).
scale = 44.0 / max(numbers[2], numbers[3])
x = (108 - numbers[2] * scale) / 2
y = (108 - numbers[3] * scale) / 2

# Legacy pre-v26 icon matches original mipmap ic_launcher.png ratio (0.486 -> 52.5dp of 108dp).
legacy_scale = 52.5 / max(numbers[2], numbers[3])
lx = (108 - numbers[2] * legacy_scale) / 2
ly = (108 - numbers[3] * legacy_scale) / 2


def g15(value):
    return format(value, ".15g")


group = (
    '<group android:scaleX="%s" android:scaleY="%s" android:translateX="%s" android:translateY="%s">\n%s</group>'
    % (g15(scale), g15(scale), g15(x), g15(y), body)
)
legacy_group = (
    '<group android:scaleX="%s" android:scaleY="%s" android:translateX="%s" android:translateY="%s">\n%s</group>'
    % (g15(legacy_scale), g15(legacy_scale), g15(lx), g15(ly), body)
)
header = (
    '<vector xmlns:android="http://schemas.android.com/apk/res/android" '
    'android:width="108dp" android:height="108dp" '
    'android:viewportWidth="108" android:viewportHeight="108">'
)
background_path = (
    '<path android:fillColor="%s" android:pathData="M0,0h108v108h-108z" />' % color(background)
)
adaptive_open = '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">'
layers = (
    '<background android:drawable="@drawable/ic_launcher_background"/>'
    '<foreground android:drawable="@drawable/ic_launcher_foreground"/>'
)
files = {
    "drawable/ic_launcher_foreground.xml": header + group + "</vector>",
    "drawable/ic_launcher_background.xml": header + background_path + "</vector>",
    "mipmap-anydpi/ic_launcher.xml": header + background_path + legacy_group + "</vector>",
    "mipmap-anydpi-v26/ic_launcher.xml": adaptive_open + layers + "</adaptive-icon>",
    "mipmap-anydpi-v33/ic_launcher.xml": adaptive_open + layers
    + '<monochrome android:drawable="@drawable/ic_launcher_foreground"/></adaptive-icon>',
}
for relative, content in files.items():
    destination = os.path.join(res, relative)
    os.makedirs(os.path.dirname(destination), exist_ok=True)
    with open(destination, "w", encoding="utf-8", newline="\n") as handle:
        handle.write(content + "\n")

# Remove only generated PNG resources when switching back to SVG.
for relative in (
    "drawable-nodpi/ic_launcher_image.png",
    "mipmap-mdpi/ic_launcher.png",
    "mipmap-hdpi/ic_launcher.png",
    "mipmap-xhdpi/ic_launcher.png",
    "mipmap-xxhdpi/ic_launcher.png",
    "mipmap-xxxhdpi/ic_launcher.png",
):
    old = os.path.join(res, relative)
    if os.path.exists(old):
        os.remove(old)

print("[OK] Launcher icons updated from SVG.")
PY
