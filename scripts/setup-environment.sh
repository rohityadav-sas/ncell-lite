#!/usr/bin/env bash
# Install/locate a JDK and the Android SDK for this project (Linux x86_64).
# Linux port of setup-environment.ps1. No root needed: everything is installed
# under your home directory.
set -Eeuo pipefail

MIN_JAVA=17
MAX_JAVA=24
COMPILE_SDK_OVERRIDE=''
BUILD_TOOLS_OVERRIDE=''
MODULE=''
PERSIST=0

JDK_FEATURE=21
ADOPTIUM_API="https://api.adoptium.net/v3/assets/latest/${JDK_FEATURE}/hotspot?os=linux&architecture=x64&image_type=jdk&vendor=eclipse"
ANDROID_CLI_INSTALLER_URL='https://dl.google.com/android/cli/latest/linux_x86_64/install.sh'
ANDROID_CLI_BINARY_URL='https://dl.google.com/android/cli/latest/linux_x86_64/android'

# shellcheck source=android-project.sh
source "$(dirname -- "${BASH_SOURCE[0]}")/android-project.sh"

usage() {
    cat <<'USAGE'
Usage: scripts/setup-environment.sh [options]

  --min-java N         Minimum JDK major version (default: 17)
  --max-java N         Maximum JDK major version (default: 24)
  --compile-sdk N      Android compile SDK (default: read from the app module)
  --build-tools VER    Build Tools version (default: managed by the Android Gradle Plugin)
  --module MODULE      Android application module (auto-detected by default)
  --persist            Add JAVA_HOME / ANDROID_HOME / PATH to ~/.bashrc (and ~/.zshrc if present)
USAGE
}

while (($#)); do
    case $1 in
        --min-java) require_arg "$@"; MIN_JAVA=$2; shift ;;
        --min-java=*) MIN_JAVA=${1#*=} ;;
        --max-java) require_arg "$@"; MAX_JAVA=$2; shift ;;
        --max-java=*) MAX_JAVA=${1#*=} ;;
        --compile-sdk) require_arg "$@"; COMPILE_SDK_OVERRIDE=$2; shift ;;
        --compile-sdk=*) COMPILE_SDK_OVERRIDE=${1#*=} ;;
        --build-tools) require_arg "$@"; BUILD_TOOLS_OVERRIDE=$2; shift ;;
        --build-tools=*) BUILD_TOOLS_OVERRIDE=${1#*=} ;;
        --module) require_arg "$@"; MODULE=$2; shift ;;
        --module=*) MODULE=${1#*=} ;;
        --persist) PERSIST=1 ;;
        -h | --help) usage; exit 0 ;;
        *) usage_error "Unknown option: $1 (see --help)." ;;
    esac
    shift
done

[[ $MIN_JAVA =~ ^[0-9]+$ && $MAX_JAVA =~ ^[0-9]+$ ]] || usage_error '--min-java and --max-java must be whole numbers.'

if [[ $(uname -s) != Linux || $(uname -m) != x86_64 ]]; then
    die 'This setup script supports 64-bit Linux (x86_64) only.' \
        "Detected: $(uname -s) $(uname -m). The Android CLI download is only published for linux_x86_64."
fi

for tool in curl tar sha256sum python3; do
    command -v "$tool" >/dev/null 2>&1 || die "Required tool not found: $tool" "Install it with: sudo dnf install $tool"
done

find_android_module "$MODULE"
read_project_requirements
COMPILE_SDK=${COMPILE_SDK_OVERRIDE:-$COMPILE_SDK}
BUILD_TOOLS_VERSION=${BUILD_TOOLS_OVERRIDE:-$BUILD_TOOLS_VERSION}
if [[ -z $COMPILE_SDK ]]; then
    die "Could not read compileSdk from $MODULE_BUILD_FILE." 'Pass --compile-sdk explicitly.'
fi

TEMP_DIRS=()
cleanup() {
    local d
    for d in "${TEMP_DIRS[@]:-}"; do
        [[ -n $d && -d $d ]] && rm -rf "$d"
    done
}
trap cleanup EXIT

# Sets TMP_DIR (no subshell, so the cleanup list stays accurate).
make_temp_dir() {
    TMP_DIR=$(mktemp -d)
    TEMP_DIRS+=("$TMP_DIR")
}

# download URL DESTINATION NAME
download() {
    local url=$1 dest=$2 name=$3
    local -a opts=(-fL --retry 3 --connect-timeout 20 -o "$dest")
    log DOWNLOAD "Downloading $name..."
    if [[ -t 1 ]]; then opts+=(--progress-bar); else opts+=(-sS); fi
    if ! curl "${opts[@]}" "$url"; then
        rm -f "$dest"
        die "Failed to download $name." "$url"
    fi
    log OK "$name download complete."
}

# ---------------------------------------------------------------- JDK ----

install_jdk() {
    local tmp meta link checksum name archive actual
    log INFO "No compatible JDK was found; installing Eclipse Temurin $JDK_FEATURE."
    make_temp_dir
    tmp=$TMP_DIR

    log CHECK 'Looking up the latest Temurin build...'
    meta=$(curl -fsSL --retry 3 "$ADOPTIUM_API") || die 'Could not query the Adoptium API.' "$ADOPTIUM_API"
    if ! { read -r link; read -r checksum; read -r name; } < <(python3 -c '
import json, sys
package = json.load(sys.stdin)[0]["binary"]["package"]
print(package["link"]); print(package["checksum"]); print(package["name"])
' <<<"$meta" 2>/dev/null); then
        die 'Unexpected response from the Adoptium API.'
    fi
    [[ $checksum =~ ^[0-9a-fA-F]{64}$ ]] || die 'The Adoptium API returned an invalid checksum.'

    archive=$tmp/$name
    download "$link" "$archive" "Temurin JDK $JDK_FEATURE"

    log CHECK 'Verifying JDK checksum...'
    actual=$(sha256sum "$archive" | cut -d' ' -f1)
    if [[ ${actual,,} != "${checksum,,}" ]]; then
        die 'JDK checksum verification failed.'
    fi
    log OK 'JDK checksum verified.'

    mkdir -p "$JAVA_INSTALL_ROOT"
    log INSTALL "Extracting Temurin JDK $JDK_FEATURE to $JAVA_INSTALL_ROOT..."
    tar -xzf "$archive" -C "$JAVA_INSTALL_ROOT"

    find_compatible_jdk "$MIN_JAVA" "$MAX_JAVA" ||
        die 'The JDK was extracted, but a compatible JDK could not be found.' \
            "Looked in $JAVA_INSTALL_ROOT for a JDK between $MIN_JAVA and $MAX_JAVA."
    log OK "Temurin JDK $JDK_MAJOR installed at $JDK_HOME"
}

log CHECK "Checking for a complete JDK $MIN_JAVA through $MAX_JAVA..."
if find_compatible_jdk "$MIN_JAVA" "$MAX_JAVA"; then
    log OK "Compatible JDK $JDK_MAJOR found at $JDK_HOME"
else
    install_jdk
fi
export JAVA_HOME=$JDK_HOME
export PATH="$JAVA_HOME/bin:$PATH"

# -------------------------------------------------------------- SDK ----

if ! find_android_sdk; then
    SDK_PATH=$DEFAULT_ANDROID_SDK
fi
if [[ ! -d $SDK_PATH ]]; then
    mkdir -p "$SDK_PATH"
    log CONFIG "Created Android SDK directory: $SDK_PATH"
fi
export ANDROID_HOME=$SDK_PATH

if [[ -n ${ANDROID_SDK_ROOT:-} ]]; then
    log WARN "ANDROID_SDK_ROOT is deprecated (currently $ANDROID_SDK_ROOT). ANDROID_HOME=$SDK_PATH is used instead; unset ANDROID_SDK_ROOT in your shell profile to avoid conflicts."
    unset ANDROID_SDK_ROOT
fi

# ------------------------------------------------------- Android CLI ----

# Sets ANDROID_CLI.
install_android_cli() {
    local tmp installer target_dir output
    make_temp_dir
    tmp=$TMP_DIR
    installer=$tmp/install.sh
    download "$ANDROID_CLI_INSTALLER_URL" "$installer" 'Android CLI installer'

    log INSTALL 'Installing Android CLI for the current user...'
    if ! output=$(bash "$installer" 2>&1); then
        printf '%s\n' "$output"
        die 'The Android CLI installer failed.'
    fi

    if ! ANDROID_CLI=$(find_android_cli); then
        log WARN 'The installer finished but `android` is not on PATH; downloading the binary directly.'
        target_dir=$HOME/.local/bin
        mkdir -p "$target_dir"
        download "$ANDROID_CLI_BINARY_URL" "$target_dir/android" 'Android CLI'
        chmod +x "$target_dir/android"
        ANDROID_CLI=$target_dir/android
    fi
}

log CHECK 'Checking Android CLI...'
if ANDROID_CLI=$(find_android_cli); then
    log OK "Android CLI found at $ANDROID_CLI"
else
    install_android_cli
    log OK "Android CLI installed at $ANDROID_CLI"
fi
ANDROID_CLI_DIR=$(dirname "$ANDROID_CLI")
export PATH="$ANDROID_CLI_DIR:$PATH"

# ------------------------------------------------------ SDK packages ----

PLATFORM_TOOLS_ADB=$SDK_PATH/platform-tools/adb
PLATFORM_JAR=$SDK_PATH/platforms/android-$COMPILE_SDK/android.jar
BUILD_TOOLS_AAPT2=''
if [[ -n $BUILD_TOOLS_VERSION ]]; then
    BUILD_TOOLS_AAPT2=$SDK_PATH/build-tools/$BUILD_TOOLS_VERSION/aapt2
else
    log INFO 'Build Tools version is managed by the Android Gradle Plugin.'
fi

# Sets MISSING_PACKAGES from what is actually on disk.
compute_missing_packages() {
    MISSING_PACKAGES=()
    [[ -f $PLATFORM_TOOLS_ADB ]] || MISSING_PACKAGES+=('platform-tools')
    [[ -f $PLATFORM_JAR ]] || MISSING_PACKAGES+=("platforms/android-$COMPILE_SDK")
    if [[ -n $BUILD_TOOLS_AAPT2 && ! -f $BUILD_TOOLS_AAPT2 ]]; then
        MISSING_PACKAGES+=("build-tools/$BUILD_TOOLS_VERSION")
    fi
}

compute_missing_packages
if ((${#MISSING_PACKAGES[@]} > 0)); then
    for attempt in 1 2; do
        log INSTALL "Installing missing Android SDK packages: ${MISSING_PACKAGES[*]}"
        # Trust the filesystem check below over the CLI's exit code.
        sdk_exit=0
        "$ANDROID_CLI" --no-metrics "--sdk=$SDK_PATH" sdk install "${MISSING_PACKAGES[@]}" || sdk_exit=$?
        compute_missing_packages
        if ((${#MISSING_PACKAGES[@]} == 0)); then
            if ((sdk_exit != 0)); then
                log WARN "Android CLI exited with code $sdk_exit after installation, but all required SDK files were verified. Continuing."
            else
                log OK 'Android SDK packages installed and verified.'
            fi
            break
        fi
        if ((attempt < 2)); then
            log WARN "SDK installation was incomplete; retrying once for: ${MISSING_PACKAGES[*]}"
            sleep 1
            continue
        fi
        die 'Android SDK installation failed.' "Still missing: ${MISSING_PACKAGES[*]}"
    done
else
    log OK 'Required Android SDK packages are already installed; no SDK download is needed.'
fi

for required in "$PLATFORM_TOOLS_ADB" "$PLATFORM_JAR" ${BUILD_TOOLS_AAPT2:+"$BUILD_TOOLS_AAPT2"}; do
    [[ -f $required ]] || die "Required Android SDK component is still missing: $required"
done

# ------------------------------------------------------------ persist ----

PROFILE_BEGIN='# >>> android-template >>>'
PROFILE_END='# <<< android-template <<<'

persist_profile() {
    local profile tmp
    for profile in "$HOME/.bashrc" "$HOME/.zshrc"; do
        if [[ $profile == "$HOME/.zshrc" && ! -f $profile ]]; then
            continue
        fi
        touch "$profile"
        tmp=$(mktemp)
        # Drop any previous block, then append the current one.
        sed "/^${PROFILE_BEGIN//\//\\/}\$/,/^${PROFILE_END//\//\\/}\$/d" "$profile" >"$tmp"
        {
            cat "$tmp"
            printf '%s\n' "$PROFILE_BEGIN"
            printf 'export JAVA_HOME="%s"\n' "$JAVA_HOME"
            printf 'export ANDROID_HOME="%s"\n' "$ANDROID_HOME"
            printf 'export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:%s:$PATH"\n' "$ANDROID_CLI_DIR"
            printf '%s\n' "$PROFILE_END"
        } >"$profile"
        rm -f "$tmp"
        log CONFIG "Updated $profile"
    done
}

printf '\n'
log OK 'Environment setup complete.'
printf '%sJAVA_HOME=%s%s\n' "$C_GRAY" "$JAVA_HOME" "$C_RESET"
printf '%sANDROID_HOME=%s%s\n' "$C_GRAY" "$ANDROID_HOME" "$C_RESET"

if ((PERSIST)); then
    persist_profile
    log INFO 'Open a new terminal (or `source ~/.bashrc`) for the variables to take effect.'
else
    log INFO 'scripts/apk.sh finds this JDK and SDK on its own. To use gradlew/adb directly in new terminals, rerun with --persist.'
fi
