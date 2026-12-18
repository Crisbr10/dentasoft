#!/usr/bin/env bash
# Writes .env.staging, the settings and secrets of the test environment (infra/compose.staging.yml, M03-T02).
# Documentation: docs/operaciones/entorno-de-pruebas.md.
#
#   - Every secret is random (`openssl rand`) and is never shown: the output only names variables.
#   - The file is created with mode 600, and only where Git ignores it.
#   - Idempotent: a variable that is already in the file is never changed. A second run adds what is missing (after
#     an update that needs a new variable, for example) and otherwise changes nothing.
#   - Nothing here names a host, an address or a domain: they are parameters (ADR 0006).
#   - The keys that encrypt patient fields (DENTASOFT_CRYPTO_*, ADR 0026) and the master key of the documents in
#     SeaweedFS (DENTASOFT_S3_SSE_KEK, ADR 0032) are generated like the other secrets, but they cannot be replaced:
#     keep them in the password manager, as they are in no backup. So is the key that signs the destruction records
#     of patients (DENTASOFT_ERASURE_RECORD_KEY, ADR 0039): without it, no record can be reapplied after a restore.
#
# The SMTP password is the only secret that is not random: it comes from the email provider. It is never an
# argument (it would stay in the shell history): the script asks for it without showing it, or reads one line from
# standard input with --smtp-clave-stdin.
#
# Usage, on the server, from the administration user, without sudo:
#   bash generar-env.sh --url-app <URL> --url-api <URL> --url-auth <URL> --url-almacenamiento <URL> \
#       --direccion-red-local <IPv4> --remitente <address> --smtp-host <host> [--smtp-puerto <port>] [--smtp-cifrado ssl|starttls|ninguno] \
#       [--smtp-usuario <user>] [--smtp-clave-stdin] [--fichero <path>] [--dry-run]
set -euo pipefail
export LC_ALL=C LANG=C
# Whatever this script creates is readable by its owner only.
umask 077

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
readonly URL_PATTERN='^https://[a-z0-9-]+(\.[a-z0-9-]+)*$'
readonly HOST_PATTERN='^[a-z0-9-]+(\.[a-z0-9-]+)*$'
readonly ADDRESS_PATTERN='^[A-Za-z0-9._%+-]+@[a-z0-9-]+(\.[a-z0-9-]+)+$'
# The home network is a private one (RFC 1918): the proxy can never be published on a public address.
readonly PRIVATE_PATTERN='^(10\.|192\.168\.|172\.(1[6-9]|2[0-9]|3[01])\.)'

# Random secrets: <variable>:<bytes of `openssl rand -hex`>. Hexadecimal on purpose: these values travel through
# an env file, SQL, JDBC and Redis, and no character of theirs needs quoting anywhere.
readonly SECRETS=(
    POSTGRES_PASSWORD:32
    DENTASOFT_DB_OWNER_PASSWORD:32
    DENTASOFT_DB_APP_PASSWORD:32
    DENTASOFT_DB_PLATFORM_PASSWORD:32
    KEYCLOAK_DB_PASSWORD:32
    KC_BOOTSTRAP_ADMIN_PASSWORD:32
    DENTASOFT_KC_BACKEND_CLIENT_SECRET:32
    DENTASOFT_REDIS_PASSWORD:32
    DENTASOFT_RATE_LIMIT_KEY:32
    DENTASOFT_CRYPTO_BLIND_INDEX_KEY:32
    DENTASOFT_S3_ACCESS_KEY:10
    DENTASOFT_S3_SECRET_KEY:20
    DENTASOFT_S3_SSE_KEK:32
    DENTASOFT_ERASURE_RECORD_KEY:32
)

ENV_FILE="$HERE/../.env.staging"
DRY_RUN=0
URL_APP=""
URL_API=""
URL_AUTH=""
URL_STORAGE=""
BIND_ADDRESS=""
MAIL_FROM=""
SMTP_HOST=""
SMTP_PORT=""
SMTP_ENCRYPTION=""
SMTP_USER=""
SMTP_PASSWORD_STDIN=0
SMTP_PASSWORD=""
# The file as it will be written, and what changes.
CONTENT=""
ADDED=()
KEPT=0
WARNINGS=0

usage() {
    cat <<'EOF'
Usage, on the server, from the administration user, without sudo:
  bash generar-env.sh --url-app <URL> --url-api <URL> --url-auth <URL> --url-almacenamiento <URL> \
      --direccion-red-local <IPv4> --remitente <address> --smtp-host <host> [options]

  --url-app <URL>              public https URL of the frontend, without a path.
  --url-api <URL>              public https URL of the API, without a path.
  --url-auth <URL>             public https URL of Keycloak, without a path.
  --url-almacenamiento <URL>   public https URL of the downloads of documents, without a path (M05-T03).
  --direccion-red-local <IPv4> address of this server in the home network: the proxy listens only there.
  --remitente <address>        sender of the emails Keycloak sends.
  --smtp-host <host>           SMTP server.
  --smtp-puerto <port>         SMTP port (default: 465 with ssl, 587 with starttls, 25 with ninguno).
  --smtp-cifrado <mode>        ssl (default), starttls or ninguno.
  --smtp-usuario <user>        SMTP user. Without it, SMTP is used without authentication.
  --smtp-clave-stdin           reads the SMTP password from one line of standard input instead of asking for it.
  --fichero <path>             file to write (default: infra/.env.staging).
  --dry-run                    shows which variables would be added and writes nothing.

A variable that is already in the file is never changed: the options are only needed for what is missing.
EOF
}

die() {
    echo "ERROR: $*" >&2
    exit 1
}
warn() {
    WARNINGS=$((WARNINGS + 1))
    echo "  warning  $*"
}

# has <variable>: the file to be written already sets it.
has() {
    printf '%s\n' "$CONTENT" | grep -q -e "^$1="
}
# stored <variable>: its value in the file to be written, the last one if it is set twice, as Compose reads it.
stored() {
    printf '%s\n' "$CONTENT" | sed -n -e "s/^$1=//p" | tail -n 1
}
append() {
    CONTENT+="$1=$2"$'\n'
    ADDED+=("$1")
}

# setting <variable> <option> <value from the option> [default]
# Keeps what the file has. Otherwise takes the option, then the default, and stops when there is neither.
setting() {
    local name=$1 option=$2 value=$3 default=${4-}
    if has "$name"; then
        KEPT=$((KEPT + 1))
        if [[ -n "$value" && "$value" != "$(stored "$name")" ]]; then
            warn "$name is already in the file with another value, and it is not changed. To change it, edit the file" \
                "(see docs/operaciones/entorno-de-pruebas.md: some values are copied into the realm on the first start)."
        fi
        return
    fi
    if [[ -z "$value" ]]; then
        [[ $# -ge 4 ]] || die "$option is required: the file does not set $name yet."
        value=$default
    fi
    append "$name" "$value"
}

random_secret() {
    local name=$1 bytes=$2 value
    if has "$name"; then
        KEPT=$((KEPT + 1))
        return
    fi
    value=$(openssl rand -hex "$bytes")
    [[ ${#value} -eq $((bytes * 2)) ]] || die "openssl rand did not return $bytes bytes for $name."
    append "$name" "$value"
}

# The keys that encrypt the sensitive fields of patients (ADR 0026). DENTASOFT_CRYPTO_FIELD_KEYS holds
# <version>:<key>, and after a rotation several of them separated by commas; DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY is the
# version new values are encrypted with. A key that is already in the file is never changed nor replaced.
#
# Unlike a password, a lost key cannot be set again: what it encrypted is not read any more. So, of the key of the
# fields and the key of the blind index, a file that has one and not the other is refused instead of completed: the
# missing line was lost, and it is in the password manager.
field_keys() {
    local key active
    if has DENTASOFT_CRYPTO_FIELD_KEYS; then
        KEPT=$((KEPT + 1))
        has DENTASOFT_CRYPTO_BLIND_INDEX_KEY ||
            die "the file sets DENTASOFT_CRYPTO_FIELD_KEYS and not DENTASOFT_CRYPTO_BLIND_INDEX_KEY. A new key would" \
                "not find the patients indexed with the lost one: restore that line from the password manager."
    else
        ! has DENTASOFT_CRYPTO_BLIND_INDEX_KEY ||
            die "the file sets DENTASOFT_CRYPTO_BLIND_INDEX_KEY and not DENTASOFT_CRYPTO_FIELD_KEYS. A new key would" \
                "not read what the lost one encrypted: restore that line from the password manager."
        key=$(openssl rand -hex 32)
        [[ ${#key} -eq 64 ]] || die "openssl rand did not return 32 bytes for DENTASOFT_CRYPTO_FIELD_KEYS."
        append DENTASOFT_CRYPTO_FIELD_KEYS "1:$key"
    fi
    if has DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY; then
        KEPT=$((KEPT + 1))
        return
    fi
    # The newest version the file has: 1 for the key generated above.
    active=$(stored DENTASOFT_CRYPTO_FIELD_KEYS | tr ',' '\n' | sed -n -e 's/^\([1-9][0-9]*\):.*$/\1/p' |
        sort -n | tail -n 1)
    [[ -n "$active" ]] || die "DENTASOFT_CRYPTO_FIELD_KEYS in the file has no <version>:<key> entry."
    append DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY "$active"
}

check() {
    local option=$1 value=$2 pattern=$3 what=$4
    [[ -z "$value" || "$value" =~ $pattern ]] || die "$option must be $what."
}

read_smtp_password() {
    if [[ "$SMTP_PASSWORD_STDIN" -eq 1 ]]; then
        IFS= read -r SMTP_PASSWORD || true
    elif [[ -t 0 ]]; then
        IFS= read -r -s -p "SMTP password (not shown): " SMTP_PASSWORD
        echo
    else
        die "there is no terminal to ask for the SMTP password: use --smtp-clave-stdin."
    fi
    [[ -n "$SMTP_PASSWORD" ]] || die "the SMTP password is empty."
    # One line, and nothing an env file would read as more than a value.
    [[ "$SMTP_PASSWORD" != *[[:space:]\"\'\\\$\`#]* ]] ||
        die "the SMTP password has a space, a quote, a backslash, \$, \` or #, which an env file cannot hold as is."
}

while [[ $# -gt 0 ]]; do
    case $1 in
        --url-app | --url-api | --url-auth | --url-almacenamiento | --direccion-red-local | --remitente | --smtp-host | --smtp-puerto | \
            --smtp-cifrado | --smtp-usuario | --fichero)
            [[ $# -ge 2 ]] || die "$1 needs a value."
            case $1 in
                --url-app) URL_APP=$2 ;;
                --url-api) URL_API=$2 ;;
                --url-auth) URL_AUTH=$2 ;;
                --url-almacenamiento) URL_STORAGE=$2 ;;
                --direccion-red-local) BIND_ADDRESS=$2 ;;
                --remitente) MAIL_FROM=$2 ;;
                --smtp-host) SMTP_HOST=$2 ;;
                --smtp-puerto) SMTP_PORT=$2 ;;
                --smtp-cifrado) SMTP_ENCRYPTION=$2 ;;
                --smtp-usuario) SMTP_USER=$2 ;;
                --fichero) ENV_FILE=$2 ;;
            esac
            shift 2
            ;;
        --smtp-clave-stdin)
            SMTP_PASSWORD_STDIN=1
            shift
            ;;
        --dry-run)
            DRY_RUN=1
            shift
            ;;
        -h | --help)
            usage
            exit 0
            ;;
        *)
            usage >&2
            die "unknown option: $1"
            ;;
    esac
done

[[ "$EUID" -ne 0 ]] || die "run it as the administration user, without sudo: the file must belong to that user."
command -v openssl >/dev/null || die "openssl is required."

check --url-app "$URL_APP" "$URL_PATTERN" "an https URL with a lowercase hostname and no port or path"
check --url-api "$URL_API" "$URL_PATTERN" "an https URL with a lowercase hostname and no port or path"
check --url-auth "$URL_AUTH" "$URL_PATTERN" "an https URL with a lowercase hostname and no port or path"
check --url-almacenamiento "$URL_STORAGE" "$URL_PATTERN" "an https URL with a lowercase hostname and no port or path"
check --remitente "$MAIL_FROM" "$ADDRESS_PATTERN" "an email address"
check --smtp-host "$SMTP_HOST" "$HOST_PATTERN" "a hostname"
check --smtp-puerto "$SMTP_PORT" '^[0-9]{1,5}$' "a port number"
check --smtp-usuario "$SMTP_USER" '^[A-Za-z0-9._@+-]+$' "made of letters, digits and . _ @ + -"
check --smtp-cifrado "$SMTP_ENCRYPTION" '^(ssl|starttls|ninguno)$' "ssl, starttls or ninguno"
# Without a user there is no authentication: the password would be dropped without a word.
[[ "$SMTP_PASSWORD_STDIN" -eq 0 || -n "$SMTP_USER" ]] ||
    die "--smtp-clave-stdin needs --smtp-usuario: without a user, the SMTP password would not be used."
if [[ -n "$BIND_ADDRESS" ]]; then
    [[ "$BIND_ADDRESS" =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}$ && "$BIND_ADDRESS" =~ $PRIVATE_PATTERN ]] ||
        die "--direccion-red-local must be a private IPv4 address (10.x, 172.16-31.x or 192.168.x): the proxy is" \
            "published there and nowhere else."
fi

ENV_DIR=$(cd "$(dirname "$ENV_FILE")" 2>/dev/null && pwd) || die "the directory of $ENV_FILE does not exist."
ENV_FILE="$ENV_DIR/$(basename "$ENV_FILE")"
[[ ! -L "$ENV_FILE" ]] || die "$ENV_FILE is a symbolic link."
# Inside a repository, only where Git ignores it: the file must never be committed.
if command -v git >/dev/null && git -C "$ENV_DIR" rev-parse --is-inside-work-tree >/dev/null 2>&1; then
    if git -C "$ENV_DIR" ls-files --error-unmatch -- "$ENV_FILE" >/dev/null 2>&1; then
        die "$ENV_FILE is tracked by Git. Secrets never go in the repository."
    fi
    git -C "$ENV_DIR" check-ignore -q -- "$ENV_FILE" ||
        die "$ENV_FILE is not ignored by Git: choose a path that .gitignore covers, such as infra/.env.staging."
fi

EXISTS=0
if [[ -e "$ENV_FILE" ]]; then
    EXISTS=1
    [[ -f "$ENV_FILE" ]] || die "$ENV_FILE is not a regular file."
    [[ -O "$ENV_FILE" ]] || die "$ENV_FILE belongs to another user."
    MODE=$(stat -c %a "$ENV_FILE")
    [[ "$MODE" == 600 ]] || die "$ENV_FILE has mode $MODE, not 600: fix it with chmod 600 and check who could read it."
    CONTENT=$(cat "$ENV_FILE")
    [[ -z "$CONTENT" ]] || CONTENT+=$'\n'
else
    CONTENT="# Settings and secrets of the Dentasoft test environment. Written by infra/staging/generar-env.sh.
# Never commit this file, never paste it and never show it on a shared screen. Keep a copy in the password manager.
"
fi

echo "File: $ENV_FILE ($([[ "$EXISTS" -eq 1 ]] && echo "exists, mode 600" || echo "does not exist yet"))"

setting DENTASOFT_URLS_APP --url-app "$URL_APP"
setting DENTASOFT_URLS_API --url-api "$URL_API"
setting DENTASOFT_URLS_AUTH --url-auth "$URL_AUTH"
setting DENTASOFT_S3_PUBLIC_ENDPOINT --url-almacenamiento "$URL_STORAGE"
HOSTS=$(printf '%s\n' "$(stored DENTASOFT_URLS_APP)" "$(stored DENTASOFT_URLS_API)" "$(stored DENTASOFT_URLS_AUTH)" \
    "$(stored DENTASOFT_S3_PUBLIC_ENDPOINT)" | sort -u | wc -l)
[[ "$HOSTS" -eq 4 ]] || die "the four URLs must have four different hostnames: the proxy tells them apart by name."
setting STAGING_BIND_ADDRESS --direccion-red-local "$BIND_ADDRESS"
setting DENTASOFT_MAIL_FROM --remitente "$MAIL_FROM"
setting DENTASOFT_KC_SMTP_HOST --smtp-host "$SMTP_HOST"

# The SMTP settings go together: this script writes the six of them in one run, so the port stands for the group.
if has DENTASOFT_KC_SMTP_PORT; then
    KEPT=$((KEPT + 6))
    [[ -z "$SMTP_PORT$SMTP_ENCRYPTION$SMTP_USER" && "$SMTP_PASSWORD_STDIN" -eq 0 ]] ||
        warn "the SMTP settings are already in the file and they are not changed. To change them, edit the file" \
            "and the realm (Keycloak copies them when it imports the realm, on the first start only)."
else
    SMTP_ENCRYPTION=${SMTP_ENCRYPTION:-ssl}
    if [[ -z "$SMTP_PORT" ]]; then
        case $SMTP_ENCRYPTION in
            ssl) SMTP_PORT=465 ;;
            starttls) SMTP_PORT=587 ;;
            ninguno) SMTP_PORT=25 ;;
        esac
    fi
    if [[ -n "$SMTP_USER" && "$DRY_RUN" -eq 0 ]]; then
        read_smtp_password
    fi
    append DENTASOFT_KC_SMTP_PORT "$SMTP_PORT"
    append DENTASOFT_KC_SMTP_SSL "$([[ "$SMTP_ENCRYPTION" == ssl ]] && echo true || echo false)"
    append DENTASOFT_KC_SMTP_STARTTLS "$([[ "$SMTP_ENCRYPTION" == starttls ]] && echo true || echo false)"
    append DENTASOFT_KC_SMTP_AUTH "$([[ -n "$SMTP_USER" ]] && echo true || echo false)"
    append DENTASOFT_KC_SMTP_USER "$SMTP_USER"
    append DENTASOFT_KC_SMTP_PASSWORD "$SMTP_PASSWORD"
    [[ "$SMTP_ENCRYPTION" != ninguno ]] || warn "SMTP without encryption: emails and the SMTP password travel in clear."
fi

setting DENTASOFT_S3_REGION "" "" us-east-1
setting DENTASOFT_S3_BUCKET "" "" dentasoft-staging-documents
# Keycloak's first administrator. It is temporary: create a personal one and delete it (see the documentation).
setting KC_BOOTSTRAP_ADMIN_USERNAME "" "" bootstrap-admin
# Before the random secrets: it refuses a file that lost one of the two keys, which they would otherwise complete.
field_keys
for secret in "${SECRETS[@]}"; do
    random_secret "${secret%%:*}" "${secret##*:}"
done

for name in ${ADDED[@]+"${ADDED[@]}"}; do
    echo "  $([[ "$DRY_RUN" -eq 1 ]] && echo "would add" || echo "added    ")  $name"
done
echo "$KEPT variable(s) already in the file are kept as they are."

if [[ ${#ADDED[@]} -eq 0 ]]; then
    echo "Nothing to add: the file is not touched. $WARNINGS warning(s)."
    exit 0
fi
if [[ "$DRY_RUN" -eq 1 ]]; then
    echo "Dry run: ${#ADDED[@]} variable(s) would be added, nothing was written. $WARNINGS warning(s)."
    exit 0
fi

# Written next to the final file and moved over it, so a failed run never leaves half a file.
TEMPORARY=$(mktemp "$ENV_FILE.XXXXXX")
trap 'rm -f "$TEMPORARY"' EXIT
printf '%s' "$CONTENT" >"$TEMPORARY"
chmod 600 "$TEMPORARY"
mv -f "$TEMPORARY" "$ENV_FILE"
trap - EXIT
[[ "$(stat -c %a "$ENV_FILE")" == 600 ]] || die "$ENV_FILE did not end with mode 600."

echo "${#ADDED[@]} variable(s) added. $WARNINGS warning(s)."
echo "Copy the file into the password manager from your own terminal. Its values are never shown here."
if [[ " ${ADDED[*]} " == *" DENTASOFT_CRYPTO_"* ]]; then
    echo "Do it now: the keys DENTASOFT_CRYPTO_* are in no backup of the database, and without them the encrypted" \
        "fields of patients cannot be read again, not even from a restored backup (ADR 0026)."
fi
if [[ " ${ADDED[*]} " == *" DENTASOFT_ERASURE_RECORD_KEY "* ]]; then
    echo "Do it now: DENTASOFT_ERASURE_RECORD_KEY, the key that signs the destruction records of patients, is in no" \
        "backup, and without it no destruction can be reapplied after a restore (ADR 0039)."
fi
if [[ " ${ADDED[*]} " == *" DENTASOFT_S3_SSE_KEK "* ]]; then
    echo "Do it now: DENTASOFT_S3_SSE_KEK, the master key of the documents in SeaweedFS, is in no backup, and" \
        "without it no stored document can be read again, not even from a restored backup (ADR 0032)."
fi
