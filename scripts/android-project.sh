#!/usr/bin/env bash
# Shared helpers for the template scripts (Linux port of android-project.ps1).
# shellcheck disable=SC2034  # globals are consumed by the scripts that source this file
# Source this file; do not run it directly.

if [[ -n "${_ANDROID_PROJECT_SH_LOADED:-}" ]]; then
    return 0
fi
_ANDROID_PROJECT_SH_LOADED=1

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd -- "$SCRIPT_DIR/.." && pwd)"

DEFAULT_ANDROID_SDK="$HOME/Android/Sdk"
JAVA_INSTALL_ROOT="${XDG_DATA_HOME:-$HOME/.local/share}/java"

# ---------------------------------------------------------------- output ----

if [[ -t 1 && -t 2 && -z "${NO_COLOR:-}" ]]; then
    C_RESET=$'\033[0m'
    C_GRAY=$'\033[90m'
    C_RED=$'\033[31m'
    C_GREEN=$'\033[32m'
    C_YELLOW=$'\033[33m'
    C_MAGENTA=$'\033[35m'
    C_CYAN=$'\033[96m'
    C_DCYAN=$'\033[36m'
    C_WHITE=$'\033[97m'
else
    C_RESET='' C_GRAY='' C_RED='' C_GREEN='' C_YELLOW='' C_MAGENTA='' C_CYAN='' C_DCYAN='' C_WHITE=''
fi

# log TYPE MESSAGE...
log() {
    local type=$1 color
    shift
    case $type in
        BUILD | CONFIG) color=$C_CYAN ;;
        CHECK) color=$C_DCYAN ;;
        DEVICE) color=$C_MAGENTA ;;
        INSTALL | CREATE | WARN) color=$C_YELLOW ;;
        OK) color=$C_GREEN ;;
        ERROR) color=$C_RED ;;
        *) color=$C_GRAY ;;
    esac
    local line
    line="${C_GRAY}[$(date +%H:%M:%S)]${C_RESET} ${color}[$type]${C_RESET} $*"
    if [[ $type == ERROR ]]; then
        printf '%s\n' "$line" >&2
    else
        printf '%s\n' "$line"
    fi
}

# key_value KEY VALUE [COLOR]
key_value() {
    printf '%s%s: %s%s%s%s\n' "$C_GRAY" "$1" "$C_RESET" "${3:-$C_WHITE}" "$2" "$C_RESET"
}

# die MESSAGE [DETAILS]  - same shape as Stop-Script in the PowerShell version.
die() {
    printf '\n' >&2
    log ERROR "$1"
    if [[ -n "${2:-}" ]]; then
        printf '%s%s%s\n' "$C_GRAY" "$2" "$C_RESET" >&2
    fi
    exit 1
}

# usage_error MESSAGE - one-line error for bad arguments.
usage_error() {
    printf '%s[ERROR]%s %s\n' "$C_RED" "$C_RESET" "$1" >&2
    exit 1
}

# require_arg OPTION [VALUE...] - fails when an option has no value.
require_arg() {
    local opt=$1
    shift
    if (($# == 0)); then
        usage_error "$opt needs a value."
    fi
}

trim() {
    local s=$1
    s=${s#"${s%%[![:space:]]*}"}
    s=${s%"${s##*[![:space:]]}"}
    printf '%s' "$s"
}

# ------------------------------------------------------------ properties ----

# properties_get FILE KEY - last value wins; comment lines and CRs ignored.
properties_get() {
    local file=$1 key=$2
    tr -d '\r' <"$file" |
        sed -nE "/^[[:space:]]*[#!]/d; s/^[[:space:]]*${key}[[:space:]]*[:=][[:space:]]*(.*)\$/\\1/p" |
        tail -n 1
}

# Undo the java.util.Properties escapes that matter for file paths.
unescape_properties_path() {
    printf '%s' "$1" | sed -e 's/\\:/:/g' -e 's/\\ / /g' -e 's/\\\\/\\/g'
}

# ---------------------------------------------------------------- module ----

readonly APP_PLUGIN_RE="id[[:space:]]*\\(?[[:space:]]*[\"']com\\.android\\.application[\"']|apply[[:space:]]+plugin[[:space:]]*:[[:space:]]*[\"']com\\.android\\.application[\"']"

# find_android_module [MODULE]
# Sets MODULE_PATH, MODULE_REL, MODULE_GRADLE_PATH, MODULE_BUILD_FILE.
find_android_module() {
    local module=${1:-} rel name f
    local -a build_files=()

    if [[ -n $module ]]; then
        rel=$(printf '%s' "$module" | sed -E 's/^[[:space:]:]+//; s/[[:space:]:]+$//; s#:#/#g')
        if [[ $rel == *..* ]]; then
            die "Invalid module '$module'." "Use a path inside the project, such as app or :mobile."
        fi
        for name in build.gradle.kts build.gradle; do
            if [[ -f $PROJECT_ROOT/$rel/$name ]]; then
                build_files+=("$PROJECT_ROOT/$rel/$name")
                break
            fi
        done
        if ((${#build_files[@]} == 0)); then
            die "Android module '$module' was not found." "Use its relative path or Gradle path, such as app or :mobile."
        fi
    else
        while IFS= read -r -d '' f; do
            if grep -E "$APP_PLUGIN_RE" "$f" | grep -qvE '\bapply[[:space:]]+false\b'; then
                build_files+=("$PROJECT_ROOT/${f#./}")
            fi
        done < <(cd "$PROJECT_ROOT" && find . \( -name .git -o -name .gradle -o -name build \) -type d -prune \
            -o -type f \( -name build.gradle.kts -o -name build.gradle \) -print0 | sort -z)
    fi

    if ((${#build_files[@]} != 1)); then
        if ((${#build_files[@]} == 0)); then
            die "No Android application module was found." \
                "Apply com.android.application in the module build file, or pass --module."
        fi
        local -a choices=()
        for f in "${build_files[@]}"; do
            choices+=("$(basename "$(dirname "$f")")")
        done
        local joined
        joined=$(printf '%s, ' "${choices[@]}")
        die "Multiple Android application modules were found (${joined%, })." "Choose one with --module."
    fi

    MODULE_BUILD_FILE=${build_files[0]}
    MODULE_PATH=$(dirname "$MODULE_BUILD_FILE")
    MODULE_REL=${MODULE_PATH#"$PROJECT_ROOT"}
    MODULE_REL=${MODULE_REL#/}
    if [[ -n $MODULE_REL ]]; then
        MODULE_GRADLE_PATH=":${MODULE_REL//\//:}"
    else
        MODULE_GRADLE_PATH=''
    fi
}

# read_project_requirements
# Sets COMPILE_SDK (may be empty) and BUILD_TOOLS_VERSION (may be empty)
# from MODULE_BUILD_FILE.
read_project_requirements() {
    local file=$MODULE_BUILD_FILE value pattern
    COMPILE_SDK=''
    for pattern in \
        's/^[[:space:]]*compileSdk[[:space:]]*=[[:space:]]*([0-9]+).*/\1/p' \
        's/^[[:space:]]*compileSdk[[:space:]]+([0-9]+).*/\1/p' \
        's/^[[:space:]]*compileSdkVersion[[:space:]]*\(?[[:space:]]*([0-9]+).*/\1/p' \
        's/^[[:space:]]*version[[:space:]]*=[[:space:]]*release\(([0-9]+).*/\1/p'; do
        value=$(sed -nE "$pattern" "$file" | head -n 1)
        if [[ -n $value ]]; then
            COMPILE_SDK=$value
            break
        fi
    done
    BUILD_TOOLS_VERSION=$(sed -nE "s/^[[:space:]]*buildToolsVersion[[:space:]]*(=|[[:space:]])[[:space:]]*[\"']([^\"']+)[\"'].*/\\2/p" "$file" | head -n 1)
}

android_project_name() {
    local f name
    for f in settings.gradle.kts settings.gradle; do
        if [[ -f $PROJECT_ROOT/$f ]]; then
            name=$(sed -nE "s/^[[:space:]]*rootProject\\.name[[:space:]]*=[[:space:]]*[\"']([^\"']+)[\"'].*/\\1/p" "$PROJECT_ROOT/$f" | head -n 1)
            if [[ -n $name ]]; then
                printf '%s\n' "$name"
                return 0
            fi
        fi
    done
    basename "$PROJECT_ROOT"
}

# ------------------------------------------------------------------ java ----

# java_major_version JAVA_HOME - prints the major version of a *complete* JDK.
java_major_version() {
    local home=$1 out major minor re
    [[ -x $home/bin/java && -x $home/bin/javac ]] || return 1
    out=$("$home/bin/java" -version 2>&1) || return 1
    out=${out%%$'\n'*}
    re='"([0-9]+)(\.([0-9]+))?'
    [[ $out =~ $re ]] || return 1
    major=${BASH_REMATCH[1]}
    minor=${BASH_REMATCH[3]:-}
    if [[ $major == 1 && -n $minor ]]; then
        major=$minor
    fi
    printf '%s\n' "$major"
}

# find_compatible_jdk [MIN] [MAX]
# Sets JDK_HOME and JDK_MAJOR; returns 1 when nothing suitable exists.
find_compatible_jdk() {
    local min=${1:-17} max=${2:-24}
    local -a candidates=()
    local java_bin d major

    [[ -n ${JAVA_HOME:-} ]] && candidates+=("$JAVA_HOME")
    if java_bin=$(command -v java 2>/dev/null) && java_bin=$(readlink -f "$java_bin"); then
        candidates+=("$(dirname "$(dirname "$java_bin")")")
    fi
    for d in "$JAVA_INSTALL_ROOT"/*/ /usr/lib/jvm/*/ "$HOME"/.sdkman/candidates/java/*/; do
        [[ -d $d ]] && candidates+=("${d%/}")
    done

    local candidate
    for candidate in "${candidates[@]}"; do
        major=$(java_major_version "$candidate") || continue
        if ((major >= min && major <= max)); then
            JDK_HOME=$candidate
            JDK_MAJOR=$major
            return 0
        fi
    done
    return 1
}

# ------------------------------------------------------------ android sdk ----

# find_android_sdk - sets SDK_PATH to the first existing candidate.
find_android_sdk() {
    local -a candidates=()
    local line local_sdk c
    if [[ -f $PROJECT_ROOT/local.properties ]]; then
        local_sdk=$(properties_get "$PROJECT_ROOT/local.properties" 'sdk\.dir')
        if [[ -n $local_sdk ]]; then
            candidates+=("$(unescape_properties_path "$local_sdk")")
        fi
    fi
    [[ -n ${ANDROID_HOME:-} ]] && candidates+=("$ANDROID_HOME")
    [[ -n ${ANDROID_SDK_ROOT:-} ]] && candidates+=("$ANDROID_SDK_ROOT")
    candidates+=("$DEFAULT_ANDROID_SDK")

    SDK_PATH=''
    for c in "${candidates[@]}"; do
        if [[ -d $c ]]; then
            SDK_PATH=$(cd -- "$c" && pwd)
            return 0
        fi
    done
    return 1
}

# find_adb - prints the adb path or fails.
find_adb() {
    if [[ -n ${SDK_PATH:-} && -x $SDK_PATH/platform-tools/adb ]]; then
        printf '%s\n' "$SDK_PATH/platform-tools/adb"
        return 0
    fi
    command -v adb
}

# find_android_cli - prints the path of the `android` CLI or fails.
find_android_cli() {
    local c
    if c=$(command -v android 2>/dev/null) && [[ -x $c ]]; then
        printf '%s\n' "$c"
        return 0
    fi
    for c in "$HOME/.local/bin/android" "$HOME/bin/android" /usr/local/bin/android; do
        if [[ -x $c ]]; then
            printf '%s\n' "$c"
            return 0
        fi
    done
    return 1
}
