#!/usr/bin/env bash
# Create the release signing key (PKCS12) and keystore.properties.
# Linux port of setup-keys.ps1.
set -Eeuo pipefail

ALIAS='release'
KEYSTORE_REL='signing/key.p12'
KEY_SIZE=3072
VALIDITY_DAYS=10000
MIN_PASSWORD_LENGTH=6
DNAME=''

# shellcheck source=android-project.sh
source "$(dirname -- "${BASH_SOURCE[0]}")/android-project.sh"

usage() {
    cat <<'USAGE'
Usage: scripts/setup-keys.sh [options]

  --alias NAME                 Key alias (default: release)
  --keystore PATH              Keystore path relative to the project (default: signing/key.p12)
  --key-size BITS              RSA key size (default: 3072)
  --validity-days DAYS         Certificate validity (default: 10000)
  --min-password-length N      Minimum password length (default: 6)
  --dname DN                   Certificate subject (default: "CN=<project name> Release")
USAGE
}

while (($#)); do
    case $1 in
        --alias) require_arg "$@"; ALIAS=$2; shift ;;
        --alias=*) ALIAS=${1#*=} ;;
        --keystore) require_arg "$@"; KEYSTORE_REL=$2; shift ;;
        --keystore=*) KEYSTORE_REL=${1#*=} ;;
        --key-size) require_arg "$@"; KEY_SIZE=$2; shift ;;
        --key-size=*) KEY_SIZE=${1#*=} ;;
        --validity-days) require_arg "$@"; VALIDITY_DAYS=$2; shift ;;
        --validity-days=*) VALIDITY_DAYS=${1#*=} ;;
        --min-password-length) require_arg "$@"; MIN_PASSWORD_LENGTH=$2; shift ;;
        --min-password-length=*) MIN_PASSWORD_LENGTH=${1#*=} ;;
        --dname) require_arg "$@"; DNAME=$2; shift ;;
        --dname=*) DNAME=${1#*=} ;;
        -h | --help) usage; exit 0 ;;
        *) usage_error "Unknown option: $1 (see --help)." ;;
    esac
    shift
done

PROPERTIES_PATH=$PROJECT_ROOT/keystore.properties
KEYSTORE_PATH=$PROJECT_ROOT/$KEYSTORE_REL
SIGNING_DIR=$(dirname "$KEYSTORE_PATH")

if [[ -z $DNAME ]]; then
    safe_name=$(android_project_name | sed 's/[],=+<>#;"\\]/_/g')
    DNAME="CN=$safe_name Release"
fi

SUCCESS=0
on_exit() {
    if ((SUCCESS == 0)) && [[ -f $KEYSTORE_PATH && ! -f $PROPERTIES_PATH ]]; then
        log WARN 'Setup failed after creating the keystore. The new keystore was left in place so it is not silently destroyed.'
    fi
}
trap on_exit EXIT

# Escape a value for java.util.Properties (keystore.properties is read by Gradle).
escape_java_property() {
    local value=$1 out='' ch i
    for ((i = 0; i < ${#value}; i++)); do
        ch=${value:i:1}
        case $ch in
            '\') out+='\\' ;;
            $'\t') out+='\t' ;;
            $'\n') out+='\n' ;;
            $'\r') out+='\r' ;;
            $'\f') out+='\f' ;;
            '=' | ':' | '#' | '!') out+="\\$ch" ;;
            ' ')
                if ((i == 0)); then out+='\ '; else out+=' '; fi
                ;;
            *) out+=$ch ;;
        esac
    done
    printf '%s' "$out"
}

check_ignore_rules() {
    local gitignore=$PROJECT_ROOT/.gitignore lines
    if [[ ! -f $gitignore ]]; then
        die '.gitignore is missing. Refusing to create private signing material.'
    fi
    lines=$(tr -d '\r' <"$gitignore" | sed -E 's/^[[:space:]]+//; s/[[:space:]]+$//')
    local properties_ignored=0 signing_ignored=0 entry
    grep -qxF 'keystore.properties' <<<"$lines" && properties_ignored=1
    for entry in 'signing/' 'signing' '*.p12' '*.jks' '*.keystore'; do
        if grep -qxF -- "$entry" <<<"$lines"; then
            signing_ignored=1
            break
        fi
    done
    if ((properties_ignored == 0 || signing_ignored == 0)); then
        die 'Private signing files are not safely ignored.' \
            'Ensure .gitignore contains keystore.properties and signing/ (or *.p12).'
    fi
}

find_keytool() {
    if [[ -n ${JAVA_HOME:-} && -x $JAVA_HOME/bin/keytool ]]; then
        printf '%s\n' "$JAVA_HOME/bin/keytool"
        return 0
    fi
    if find_compatible_jdk && [[ -x $JDK_HOME/bin/keytool ]]; then
        printf '%s\n' "$JDK_HOME/bin/keytool"
        return 0
    fi
    command -v keytool
}

read_password() {
    local first second
    while true; do
        read -r -s -p "Release signing password (minimum $MIN_PASSWORD_LENGTH characters): " first || die 'No password was entered.'
        printf '\n' >&2
        if ((${#first} < MIN_PASSWORD_LENGTH)); then
            log WARN "Password must be at least $MIN_PASSWORD_LENGTH characters."
            continue
        fi
        if printf '%s' "$first" | LC_ALL=C grep -q '[^ -~]'; then
            log WARN 'Use printable ASCII characters only (keystore.properties is read as ISO-8859-1).'
            continue
        fi
        read -r -s -p 'Confirm password: ' second || die 'No password was entered.'
        printf '\n' >&2
        if [[ $first != "$second" ]]; then
            log WARN 'Passwords do not match. Try again.'
            continue
        fi
        PASSWORD=$first
        return 0
    done
}

log CHECK 'Checking release-signing prerequisites...'
check_ignore_rules

KEYTOOL=$(find_keytool) || die 'keytool was not found.' 'Run ./scripts/setup-environment.sh first, then run ./scripts/setup-keys.sh.'
log OK "Using keytool: $KEYTOOL"

if [[ -f $PROPERTIES_PATH ]]; then
    existing_store=$(unescape_properties_path "$(trim "$(properties_get "$PROPERTIES_PATH" storeFile)")")
    if [[ -n $existing_store ]]; then
        if [[ $existing_store == /* ]]; then existing_path=$existing_store; else existing_path=$PROJECT_ROOT/$existing_store; fi
        if [[ -f $existing_path ]]; then
            printf '\n'
            log WARN 'Release signing is already configured.'
            key_value Keystore "$existing_path" "$C_CYAN"
            existing_alias=$(properties_get "$PROPERTIES_PATH" keyAlias)
            [[ -n $existing_alias ]] && key_value Alias "$existing_alias" "$C_CYAN"
            printf '\n'
            SUCCESS=1
            exit 0
        fi
    fi
    die 'keystore.properties already exists but does not point to an existing keystore.' \
        'Fix or remove it before creating a new signing identity.'
fi

if [[ -e $KEYSTORE_PATH ]]; then
    die "A keystore already exists at $KEYSTORE_PATH." 'Refusing to overwrite it. Back it up or remove it intentionally, then rerun.'
fi

if [[ ! $ALIAS =~ ^[A-Za-z0-9._-]+$ ]]; then
    die 'Key alias may contain only letters, numbers, dot, underscore and hyphen.'
fi

if [[ ! -t 0 ]]; then
    die 'A terminal is required to enter the signing password.' 'Run this script from an interactive shell.'
fi

umask 077
mkdir -p "$SIGNING_DIR"
chmod 700 "$SIGNING_DIR"

PASSWORD=''
read_password

log CREATE 'Creating PKCS12 Android release signing key...'
if ! output=$(ANDROID_RELEASE_PASSWORD=$PASSWORD "$KEYTOOL" -genkeypair \
    -keystore "$KEYSTORE_PATH" -storetype PKCS12 -alias "$ALIAS" \
    -keyalg RSA -keysize "$KEY_SIZE" -validity "$VALIDITY_DAYS" \
    -dname "$DNAME" \
    -storepass:env ANDROID_RELEASE_PASSWORD -keypass:env ANDROID_RELEASE_PASSWORD 2>&1); then
    die 'keytool failed to create the release key.' "$output"
fi

[[ -f $KEYSTORE_PATH ]] || die 'keytool reported success, but the PKCS12 keystore was not created.'

log CHECK 'Verifying PKCS12 keystore and alias...'
if ! output=$(ANDROID_RELEASE_PASSWORD=$PASSWORD "$KEYTOOL" -list -v \
    -keystore "$KEYSTORE_PATH" -storetype PKCS12 -alias "$ALIAS" \
    -storepass:env ANDROID_RELEASE_PASSWORD 2>&1); then
    die 'The generated PKCS12 keystore could not be verified.' "$output"
fi

log CONFIG 'Writing keystore.properties...'
{
    printf 'storeFile=%s\n' "$(escape_java_property "$KEYSTORE_REL")"
    printf 'storePassword=%s\n' "$(escape_java_property "$PASSWORD")"
    printf 'keyAlias=%s\n' "$(escape_java_property "$ALIAS")"
    printf 'keyPassword=%s\n' "$(escape_java_property "$PASSWORD")"
} >"$PROPERTIES_PATH"
chmod 600 "$PROPERTIES_PATH" "$KEYSTORE_PATH"
PASSWORD=''

SUCCESS=1
printf '\n'
log OK 'Release signing is configured.'
key_value Keystore "$KEYSTORE_PATH" "$C_CYAN"
key_value Alias "$ALIAS (PKCS12)" "$C_CYAN"
