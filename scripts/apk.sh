#!/usr/bin/env bash
# Build (and optionally install) a Debug/Release APK or a Release AAB.
# Linux port of apk.ps1.
set -Eeuo pipefail

DEBUG=0
RELEASE=0
AAB=0
INSTALL=0
ICON=''
ICON_GIVEN=0
ICON_SOURCE=''
ICON_SOURCE_GIVEN=0
MODULE=''

# shellcheck source=android-project.sh
source "$(dirname -- "${BASH_SOURCE[0]}")/android-project.sh"

usage() {
    cat <<'USAGE'
Usage: scripts/apk.sh [options]

Build type (default: Debug APK)
  --debug               Debug APK
  --release             Signed Release APK (needs scripts/setup-keys.sh once)
  --aab                 Signed Release AAB (also runs unit tests and release lint)

Other options
  --install             Install the APK on a connected device with adb
  --icon svg|png        Use assets/icon/icon.svg or icon.png
  --icon-source FILE    Use a specific .svg/.png icon file
  --module MODULE       Android application module (auto-detected by default)
  -h, --help            Show this help
USAGE
}

while (($#)); do
    case $1 in
        --debug) DEBUG=1 ;;
        --release) RELEASE=1 ;;
        --aab) AAB=1 ;;
        --install) INSTALL=1 ;;
        --icon) require_arg "$@"; ICON=$2; ICON_GIVEN=1; shift ;;
        --icon=*) ICON=${1#*=}; ICON_GIVEN=1 ;;
        --icon-source) require_arg "$@"; ICON_SOURCE=$2; ICON_SOURCE_GIVEN=1; shift ;;
        --icon-source=*) ICON_SOURCE=${1#*=}; ICON_SOURCE_GIVEN=1 ;;
        --module) require_arg "$@"; MODULE=$2; shift ;;
        --module=*) MODULE=${1#*=} ;;
        -h | --help) usage; exit 0 ;;
        *) usage_error "Unknown option: $1 (see --help)." ;;
    esac
    shift
done

# --- Validate arguments ------------------------------------------------------

if ((ICON_GIVEN)); then
    ICON=$(trim "$ICON" | tr '[:upper:]' '[:lower:]')
    if [[ $ICON != png && $ICON != svg ]]; then
        usage_error '--icon must be png or svg. Example: ./scripts/apk.sh --release --icon png'
    fi
    if ((ICON_SOURCE_GIVEN)); then
        usage_error 'Use either --icon or --icon-source, not both.'
    fi
    ICON_SOURCE=assets/icon/icon.$ICON
fi
if ((ICON_SOURCE_GIVEN)) && [[ -z $(trim "$ICON_SOURCE") ]]; then
    usage_error '--icon-source needs a file path. Example: --icon-source assets/icon/icon.png'
fi
if [[ -n $ICON_SOURCE ]]; then
    if [[ $ICON_SOURCE == /* ]]; then icon_path=$ICON_SOURCE; else icon_path=$PROJECT_ROOT/$ICON_SOURCE; fi
    [[ -f $icon_path ]] || usage_error "Icon file not found: $icon_path"
    icon_ext=$(printf '%s' "${icon_path##*.}" | tr '[:upper:]' '[:lower:]')
    if [[ $icon_ext != png && $icon_ext != svg ]]; then
        usage_error 'Icon source must be a .png or .svg file.'
    fi
fi

((DEBUG && RELEASE)) && usage_error 'Choose only one build type: --debug or --release.'
((AAB && DEBUG)) && usage_error 'An AAB is always a Release build. Remove --debug.'
((AAB && INSTALL)) && usage_error 'Android cannot install an AAB directly. Remove --install and upload the AAB to Google Play.'

if ((RELEASE || AAB)); then VARIANT=Release; else VARIANT=Debug; fi
VARIANT_LOWER=$(printf '%s' "$VARIANT" | tr '[:upper:]' '[:lower:]')
if ((AAB)); then ARTIFACT_TYPE=AAB; else ARTIFACT_TYPE=APK; fi

find_android_module "$MODULE"
GRADLE_WRAPPER=$PROJECT_ROOT/gradlew
if ((AAB)); then
    ARTIFACT_ROOT=$MODULE_PATH/build/outputs/bundle
else
    ARTIFACT_ROOT=$MODULE_PATH/build/outputs/apk
fi

# --- Helpers -----------------------------------------------------------------

# Sets SIGN_REASON when signing is not ready.
release_signing_ready() {
    local props=$PROJECT_ROOT/keystore.properties key value store_file='' keystore_path
    if [[ ! -f $props ]]; then
        SIGN_REASON='keystore.properties is missing.'
        return 1
    fi
    for key in storeFile storePassword keyAlias keyPassword; do
        value=$(properties_get "$props" "$key")
        if [[ -z ${value//[[:space:]]/} ]]; then
            SIGN_REASON="keystore.properties is missing a value for '$key'."
            return 1
        fi
        [[ $key == storeFile ]] && store_file=$value
    done
    store_file=$(unescape_properties_path "$(trim "$store_file")")
    if [[ $store_file == /* ]]; then keystore_path=$store_file; else keystore_path=$PROJECT_ROOT/$store_file; fi
    if [[ ! -f $keystore_path ]]; then
        SIGN_REASON="Signing keystore was not found: $keystore_path"
        return 1
    fi
    return 0
}

# Sets ARTIFACT_PATH to the newest matching artifact (preferring the variant).
find_built_artifact() {
    local pattern='*.apk' all matches choice
    ((AAB)) && pattern='*.aab'
    ARTIFACT_PATH=''
    [[ -d $ARTIFACT_ROOT ]] || return 1
    all=$(find "$ARTIFACT_ROOT" -type f -name "$pattern" -printf '%T@\t%P\n' | sort -rn | cut -f2-)
    [[ -n $all ]] || return 1
    matches=$(grep -i -- "$VARIANT_LOWER" <<<"$all" || true)
    choice=$(head -n 1 <<<"${matches:-$all}")
    ARTIFACT_PATH=$ARTIFACT_ROOT/$choice
}

apk_package_name() {
    local metadata name
    metadata=$(dirname "$1")/output-metadata.json
    [[ -f $metadata ]] || return 0
    name=$(sed -nE 's/.*"applicationId"[[:space:]]*:[[:space:]]*"([^"]+)".*/\1/p' "$metadata" | head -n 1)
    if [[ $name =~ ^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$ ]]; then
        printf '%s' "$name"
    fi
}

# install_failure OUTPUT PACKAGE_NAME
install_failure() {
    local output=$1 package=${2:-}
    if grep -qE 'INSTALL_FAILED_UPDATE_INCOMPATIBLE|signatures do not match' <<<"$output"; then
        if [[ -z $package ]]; then
            die 'Installed app uses a different signing key.' \
"Uninstall the existing version of this app, then run this command again:

  ./scripts/apk.sh --release --install

Warning: uninstalling removes that app's saved data."
        fi
        die 'Installed app uses a different signing key.' \
"The existing $package app was signed with another key.
Uninstall the old app, then run this command again:

  adb uninstall $package
  ./scripts/apk.sh --release --install

Warning: uninstalling removes that app's saved data."
    fi
    if grep -q 'INSTALL_FAILED_VERSION_DOWNGRADE' <<<"$output"; then
        die 'The installed app has a higher versionCode.' \
"Increase versionCode for the new build, or uninstall the installed app before retrying.
Uninstalling removes that app's saved data."
    fi
    if grep -q 'INSTALL_FAILED_INSUFFICIENT_STORAGE' <<<"$output"; then
        die 'The phone does not have enough free storage.' 'Free some storage on the phone, then retry.'
    fi
    if grep -q 'INSTALL_FAILED_USER_RESTRICTED' <<<"$output"; then
        die 'Android blocked the installation.' 'Unlock the phone and check its USB/install security settings, then retry.'
    fi
    if grep -q 'INSTALL_FAILED_OLDER_SDK' <<<"$output"; then
        die 'This Android version is too old for the APK.' 'Use a supported Android device.'
    fi
    die 'APK installation failed.' "$(trim "$output")"
}

# --- Preconditions -----------------------------------------------------------

if [[ ! -f $GRADLE_WRAPPER ]]; then
    die 'Gradle wrapper is missing.' "$GRADLE_WRAPPER"
fi
# A checkout made on Windows can leave CRLF line endings, which break the shebang.
if grep -q $'\r' "$GRADLE_WRAPPER"; then
    log WARN 'gradlew has Windows (CRLF) line endings; converting to LF.'
    sed -i 's/\r$//' "$GRADLE_WRAPPER"
fi
[[ -x $GRADLE_WRAPPER ]] || chmod +x "$GRADLE_WRAPPER"

if [[ -n ${JAVA_HOME:-} && -x $JAVA_HOME/bin/java ]]; then
    :
elif find_compatible_jdk; then
    export JAVA_HOME=$JDK_HOME
elif command -v java >/dev/null 2>&1; then
    log WARN 'No JDK between 17 and 24 was found; using the java on PATH, which Gradle may reject.'
else
    die 'Java is not configured.' 'Run ./scripts/setup-environment.sh, then retry.'
fi

find_android_sdk || die 'Android SDK is not configured.' 'Run ./scripts/setup-environment.sh, then retry.'
export ANDROID_HOME=$SDK_PATH
unset ANDROID_SDK_ROOT

if ((RELEASE || AAB)); then
    if ! release_signing_ready; then
        if ((AAB)); then retry_command='./scripts/apk.sh --aab'; else retry_command='./scripts/apk.sh --release'; fi
        die 'Release signing is not configured.' "$SIGN_REASON
Run ./scripts/setup-keys.sh, then retry $retry_command."
    fi
fi

# --- Build -------------------------------------------------------------------

log BUILD "Building $VARIANT $ARTIFACT_TYPE..."
icon_args=()
[[ -n $ICON_SOURCE ]] && icon_args+=(--source "$ICON_SOURCE")
[[ -n $MODULE_REL ]] && icon_args+=(--module "$MODULE_REL")
bash "$SCRIPT_DIR/update-icon.sh" "${icon_args[@]}" || exit 1

if ((AAB)); then
    gradle_tasks=("$MODULE_GRADLE_PATH:testDebugUnitTest" "$MODULE_GRADLE_PATH:lintRelease" "$MODULE_GRADLE_PATH:bundleRelease")
else
    gradle_tasks=("$MODULE_GRADLE_PATH:assemble$VARIANT")
fi

start=$(date +%s.%N)
gradle_exit=0
(cd "$PROJECT_ROOT" && "$GRADLE_WRAPPER" "${gradle_tasks[@]}") || gradle_exit=$?
elapsed=$(awk -v s="$start" -v e="$(date +%s.%N)" 'BEGIN { printf "%.1f", e - s }')

if ((gradle_exit != 0)); then
    die "Gradle $VARIANT $ARTIFACT_TYPE build failed." "Exit code: $gradle_exit"
fi

find_built_artifact || die "Build finished, but no $ARTIFACT_TYPE was found." "$ARTIFACT_ROOT"

size_bytes=$(stat -c %s "$ARTIFACT_PATH")
if ((size_bytes == 0)); then
    die "Build finished, but the $ARTIFACT_TYPE is empty."
fi
display_size=$(awk -v b="$size_bytes" 'BEGIN { if (b / 1024 > 1024) printf "%.2f MB", b / 1048576; else printf "%.2f KB", b / 1024 }')

printf '\n'
log OK "$VARIANT $ARTIFACT_TYPE ready in ${elapsed}s"
key_value Path "$ARTIFACT_PATH" "$C_CYAN"
key_value Size "$display_size" "$C_GREEN"

if ((AAB)); then
    exit 0
fi

is_unsigned=0
if [[ $(basename "$ARTIFACT_PATH") == *[Uu][Nn][Ss][Ii][Gg][Nn][Ee][Dd]* ]]; then
    is_unsigned=1
    log WARN 'The generated release APK is unsigned. Configure release signing before distributing or installing it.'
fi

((INSTALL)) || exit 0

if ((is_unsigned)); then
    die 'Cannot install an unsigned APK.' 'Configure release signing or use a Debug build.'
fi

# --- Install -----------------------------------------------------------------

printf '\n'
log CHECK 'Checking connected Android device...'

ADB=$(find_adb) || die 'ADB was not found.' 'Run ./scripts/setup-environment.sh, then retry.'

if ! output=$("$ADB" start-server 2>&1); then
    die 'Failed to start the ADB server.' "$output"
fi
if ! devices_output=$("$ADB" devices 2>&1); then
    die 'Failed to query ADB devices.' "$devices_output"
fi

authorized=()
problem_devices=()
device_re='^([^[:space:]]+)[[:space:]]+(device|unauthorized|offline)([[:space:]]|$)'
while IFS= read -r line; do
    line=${line%$'\r'}
    if [[ $line =~ $device_re ]]; then
        if [[ ${BASH_REMATCH[2]} == device ]]; then
            authorized+=("${BASH_REMATCH[1]}")
        else
            problem_devices+=("${BASH_REMATCH[1]} (${BASH_REMATCH[2]})")
        fi
    fi
done <<<"$devices_output"

join_by_comma() {
    local IFS=','
    local joined="$*"
    printf '%s' "${joined//,/, }"
}

if ((${#authorized[@]} == 0)); then
    if ((${#problem_devices[@]} > 0)); then
        die 'No authorized Android device is available.' \
            "$(join_by_comma "${problem_devices[@]}"). Unlock the device and accept the USB debugging prompt."
    fi
    die 'No Android device is connected.' 'Connect a device with USB debugging enabled, then retry with --install.'
fi

serial=''
if [[ -n ${ANDROID_SERIAL:-} ]]; then
    for candidate in "${authorized[@]}"; do
        [[ $candidate == "$ANDROID_SERIAL" ]] && serial=$candidate
    done
fi
if [[ -z $serial ]]; then
    if ((${#authorized[@]} == 1)); then
        serial=${authorized[0]}
    else
        die 'Multiple Android devices are connected.' \
            "$(join_by_comma "${authorized[@]}"). Set ANDROID_SERIAL or leave only one device connected."
    fi
fi

model=$("$ADB" -s "$serial" shell getprop ro.product.model 2>/dev/null | tr -d '\r' || true)
model=$(trim "$model")
[[ -n $model ]] || model=$serial
log DEVICE "$model [$serial]"

log INSTALL "Installing $(basename "$ARTIFACT_PATH") with ADB..."
install_exit=0
install_output=$("$ADB" -s "$serial" install -r "$ARTIFACT_PATH" 2>&1) || install_exit=$?
if ((install_exit != 0)); then
    install_failure "$install_output" "$(apk_package_name "$ARTIFACT_PATH")"
fi

log OK 'APK installed successfully using ADB.'
