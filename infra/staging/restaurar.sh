#!/usr/bin/env bash
# Restore drill of a backup of the test environment (M03-T06, ADR 0025): decrypts one copy with the private
# key, restores both databases into a disposable PostgreSQL and checks them against the manifest of the copy.
# Then it checks that the encrypted fields of the restored copy decrypt with the keys of the fields
# (DENTASOFT_CRYPTO_*, ADR 0026), which are in no copy: without them a restored copy has no identity documents,
# medical histories nor allergies. Documentation: docs/operaciones/copias-y-monitorizacion.md.
#
# It runs where the private key is, which is never the server: on the administrator's computer (Linux, or Git
# Bash on Windows with Docker Desktop), on a copy brought from the server with scp.
#
# What it guarantees:
#   - It never touches the test environment: it only starts, writes and removes the Compose project
#     `dentasoft-restauracion`, which publishes no port, has no route out and keeps its data in memory.
#   - The private key and the clear text only exist in the memory of containers without network. The drill
#     writes nothing decrypted to a disk, and Caddy's private key is never shown: only its presence is checked.
#   - The keys of the fields travel on the standard input of a container without network, never as arguments,
#     and the check prints which columns decrypt, never a key nor a value.
#   - It changes nothing in the copy.
#
# Two more uses, with the same tools image, so the administrator's computer needs nothing but Docker:
#   - --generar-clave makes the key pair of the copies. The private key goes to a new file and is never shown.
#   - --extraer writes one decrypted file of a copy to its standard output, for a real recovery: piped over SSH
#     into the server, the clear text never rests on a disk. It refuses to write to a terminal.
#
# Usage:
#   bash infra/staging/restaurar.sh --copia <directory of one copy> --clave <age identity file> \
#       --claves-cifrado <file with the DENTASOFT_CRYPTO_* lines>
#   bash infra/staging/restaurar.sh --copia <dir> --clave <file> --claves-cifrado <file> --conservar
#                                                                              leaves the PostgreSQL running
#   bash infra/staging/restaurar.sh --retirar                                  removes it
#   bash infra/staging/restaurar.sh --generar-clave <new file>                 makes the key pair
#   bash infra/staging/restaurar.sh --copia <dir> --clave <file> --extraer <file of the copy> | ...
set -euo pipefail
export LC_ALL=C LANG=C
# Git Bash would rewrite the container paths in the arguments of docker.
export MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL='*'

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
INFRA=$(dirname "$HERE")
readonly INFRA
# shellcheck source=infra/staging/copias-comun.sh
source "$HERE/copias-comun.sh"

readonly IDENTITY=/run/clave/identidad
# The encrypted columns of the application. EncryptedColumnsTests (backend) keeps this list equal to its converters.
readonly ENCRYPTED_COLUMNS=(patient.national_id medical_history.conditions medical_history.medications medical_history.notes allergy.substance allergy.notes medical_history_version.conditions medical_history_version.medications medical_history_version.notes allergy_version.substance allergy_version.notes document.original_name appointment.reason appointment.notes appointment.special_case_reason patient_legal_hold.note)
readonly FIELD_KEYS_PATTERN='^[1-9][0-9]{0,5}:[0-9a-fA-F]{64}(,[1-9][0-9]{0,5}:[0-9a-fA-F]{64})*$'
readonly INDEX_KEY_PATTERN='^[0-9a-fA-F]{64}$'
COPY="" KEY="" KEEP=0 REMOVE=0 STARTED=0 NEW_KEY="" EXTRACT="" FIELD_KEYS_FILE=""

usage() {
    cat <<'EOF'
Usage: bash infra/staging/restaurar.sh --copia <directory> --clave <age identity file> --claves-cifrado <file>
                                       [--conservar]
       bash infra/staging/restaurar.sh --retirar
       bash infra/staging/restaurar.sh --generar-clave <new file>
       bash infra/staging/restaurar.sh --copia <directory> --clave <age identity file> --extraer <file> | ...

  --copia      one copy, as it is in the destination (its *.age files and SHA256SUMS)
  --clave      the private key of the copies (the file age-keygen wrote); it never leaves this machine
  --claves-cifrado  a file with the lines DENTASOFT_CRYPTO_FIELD_KEYS=... and DENTASOFT_CRYPTO_BLIND_INDEX_KEY=...
               of the environment, from the password manager: they are in no copy. Only those two lines are read.
  --conservar  leave the disposable PostgreSQL running, to look at the restored data
  --retirar    remove the disposable PostgreSQL left by --conservar
  --generar-clave  make the key pair of the copies: the private key goes to that new file, the public one is shown
  --extraer    write one decrypted file of the copy (dentasoft.dump.age...) to the standard output, into a pipe
EOF
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        --copia | --clave | --generar-clave | --extraer | --claves-cifrado)
            [[ $# -ge 2 ]] || die "$1 needs a value."
            case "$1" in
                --copia) COPY=$2 ;;
                --clave) KEY=$2 ;;
                --claves-cifrado) FIELD_KEYS_FILE=$2 ;;
                --generar-clave) NEW_KEY=$2 ;;
                --extraer) EXTRACT=$2 ;;
            esac
            shift 2
            ;;
        --conservar)
            KEEP=1
            shift
            ;;
        --retirar)
            REMOVE=1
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

# One use per run: an option that would be ignored is refused instead.
bad_usage() {
    usage >&2
    echo "ERROR: $*" >&2
    exit 2
}
if [[ "$REMOVE" -eq 1 && (-n "$COPY$KEY$NEW_KEY$EXTRACT$FIELD_KEYS_FILE" || "$KEEP" -eq 1) ]]; then
    bad_usage "--retirar takes no other option."
fi
if [[ -n "$NEW_KEY" && (-n "$COPY$KEY$EXTRACT$FIELD_KEYS_FILE" || "$KEEP" -eq 1) ]]; then
    bad_usage "--generar-clave takes no other option."
fi
[[ -z "$EXTRACT" || "$KEEP" -eq 0 ]] || bad_usage "--extraer starts no PostgreSQL: --conservar does not apply."
[[ -z "$EXTRACT" || -z "$FIELD_KEYS_FILE" ]] || bad_usage "--extraer decrypts no field: --claves-cifrado does not apply."
if [[ -n "$COPY$KEY" && -z "$EXTRACT" && -z "$FIELD_KEYS_FILE" ]]; then
    bad_usage "the drill needs --claves-cifrado: the keys of the encrypted fields are in no copy, only in the password manager."
fi

command -v docker >/dev/null || die "docker is required."
docker info >/dev/null 2>&1 || die "Docker is not reachable."

if [[ "$REMOVE" -eq 1 ]]; then
    disposable_down
    echo "The disposable PostgreSQL ($RESTORE_PROJECT) is removed."
    exit 0
fi

if [[ -n "$NEW_KEY" ]]; then
    # Never over a file: it could be the only copy of the key that opens the copies already made.
    [[ ! -e "$NEW_KEY" ]] || die "$NEW_KEY already exists: a key is never overwritten."
    ensure_tools_image
    # The key goes from the container to the file. What age-keygen says on stderr is not needed.
    # A failed run leaves no file behind: it would block the next one.
    (umask 077 && docker run "${SANDBOX[@]}" --user 65534:65534 "$TOOLS_IMAGE" age-keygen >"$NEW_KEY" 2>/dev/null) || {
        rm -f -- "$NEW_KEY"
        die "the key could not be made."
    }
    RECIPIENT=$(sed -n 's/^# public key: //p' "$NEW_KEY")
    [[ "$RECIPIENT" =~ $RECIPIENT_PATTERN ]] || {
        rm -f -- "$NEW_KEY"
        die "age-keygen did not write a key."
    }
    echo "The private key is in $NEW_KEY. Keep it in the password manager and in an offline copy outside the"
    echo "house, and never on the server: without it no copy can be read."
    echo "The public key, for instalar-copias.sh --destinatario:"
    echo "$RECIPIENT"
    exit 0
fi

[[ -n "$COPY" && -n "$KEY" ]] || { usage >&2; exit 2; }
[[ -d "$COPY" && -s "$COPY/SHA256SUMS" ]] || die "$COPY is not a copy: it has no SHA256SUMS."
[[ -r "$KEY" ]] || die "the key file cannot be read."
grep -q '^AGE-SECRET-KEY-1' "$KEY" || die "the key file is not an age identity (a line that starts with AGE-SECRET-KEY-1)."
FIELD_KEYS="" INDEX_KEY=""
if [[ -n "$FIELD_KEYS_FILE" ]]; then
    # Read before anything starts, so a wrong file stops the drill at once. Errors name the variable, never a value.
    [[ -r "$FIELD_KEYS_FILE" ]] || die "the file of --claves-cifrado cannot be read."
    FIELD_KEYS=$(setting "$FIELD_KEYS_FILE" DENTASOFT_CRYPTO_FIELD_KEYS | tr -d '\r')
    INDEX_KEY=$(setting "$FIELD_KEYS_FILE" DENTASOFT_CRYPTO_BLIND_INDEX_KEY | tr -d '\r')
    [[ -n "$FIELD_KEYS" && -n "$INDEX_KEY" ]] ||
        die "the file of --claves-cifrado needs the lines DENTASOFT_CRYPTO_FIELD_KEYS=... and DENTASOFT_CRYPTO_BLIND_INDEX_KEY=..., from the password manager."
    [[ "$FIELD_KEYS" =~ $FIELD_KEYS_PATTERN ]] ||
        die "DENTASOFT_CRYPTO_FIELD_KEYS is not a list of <version>:<64 hexadecimal digits>."
    [[ "$INDEX_KEY" =~ $INDEX_KEY_PATTERN ]] || die "DENTASOFT_CRYPTO_BLIND_INDEX_KEY is not 64 hexadecimal digits."
fi

on_exit() {
    local code=$?
    trap - EXIT
    if [[ "$STARTED" -eq 1 && "$KEEP" -eq 0 ]]; then disposable_down; fi
    exit "$code"
}
trap on_exit EXIT

# decrypt <age file> [command...]: the clear text on stdout, or the output of the command that reads it.
decrypt() {
    local file=$1
    shift
    [[ $# -gt 0 ]] || set -- age --decrypt --identity "$IDENTITY"
    decrypt_with "$KEY" "$@" <"$file" 2>/dev/null
}

# expect <label> <expected> <actual>
expect() {
    [[ "$2" == "$3" ]] || die "$1: the restored copy differs from its manifest."
    echo "  ok   $1"
}

# The JDK image the backend is built with (backend/Dockerfile, pinned by digest): the check of the fields needs
# nothing else, and Dependabot keeps it up to date.
jdk_image() {
    local image
    image=$(sed -n 's/^FROM \(eclipse-temurin:[^ ]*-jdk[^ ]*\) AS build$/\1/p' "$INFRA/../backend/Dockerfile" | head -n 1)
    [[ "$image" =~ @sha256:[0-9a-f]{64}$ ]] || die "the JDK image of backend/Dockerfile is not pinned by digest."
    printf '%s' "$image"
}

# encrypted_values <container>: for each encrypted column of the restored dentasoft, one stored value of each key
# version it holds (after a rotation, the older versions too), as <clinic>|<table.column>|<value>|<its blind index,
# or nothing>. Encrypted values only: never clear text. A query that fails fails the whole function: a column must
# never be left unchecked without saying so.
encrypted_values() {
    local container=$1 entry table column columns index
    for entry in "${ENCRYPTED_COLUMNS[@]}"; do
        table=${entry%.*} column=${entry#*.}
        # The superuser of the disposable PostgreSQL is not bound by row level security, and a copy made before
        # the column existed has nothing to check in it.
        columns=$(restored_query "$container" "SELECT string_agg(column_name, ',' ORDER BY column_name)
            FROM information_schema.columns WHERE table_schema = 'public' AND table_name = '$table'
            AND column_name IN ('$column', '${column}_hash')") || return 1
        [[ ",$columns," == *",$column,"* ]] || continue
        index="''"
        [[ ",$columns," != *",${column}_hash,"* ]] || index="coalesce(${column}_hash, '')"
        restored_query "$container" "SELECT DISTINCT ON (split_part($column, ':', 1))
            tenant_id || '|$entry|' || $column || '|' || $index
            FROM public.$table WHERE $column IS NOT NULL ORDER BY split_part($column, ':', 1)" || return 1
    done
}

restored_query() {
    docker exec "$1" psql --username postgres --no-password --dbname dentasoft --no-psqlrc --quiet --tuples-only \
        --no-align --set ON_ERROR_STOP=1 --command "$2"
}

# check_fields <JDK image> <values>: the keys and the values on the standard input of a JDK container without
# network, where copias/CheckEncryptedFields.java checks them. The source goes in an environment variable: it is no
# secret.
check_fields() {
    local image=$1 source
    source=$(cat "$HERE/copias/CheckEncryptedFields.java")
    # shellcheck disable=SC2016  # expanded by the shell of the container, not by this one
    { printf 'field-keys=%s\nblind-index-key=%s\n' "$FIELD_KEYS" "$INDEX_KEY"; printf '%s\n' "$2"; } |
        docker run "${SANDBOX[@]}" --user 65534:65534 --tmpfs /tmp:size=64m,mode=1777 \
            --env "CHECK_SOURCE=$source" "$image" sh -c '
                printf "%s\n" "$CHECK_SOURCE" >/tmp/CheckEncryptedFields.java
                exec java -XX:-UsePerfData -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xmx96m \
                    /tmp/CheckEncryptedFields.java'
}

if [[ -n "$EXTRACT" ]]; then
    # Only a file of the copy, by its name: never a path.
    [[ "$EXTRACT" =~ ^[a-z0-9-]+\.(dump|tar|txt)\.age$ && -f "$COPY/$EXTRACT" ]] ||
        die "--extraer takes the name of one file of the copy (dentasoft.dump.age, keycloak.dump.age...)."
    [[ ! -t 1 ]] || die "--extraer writes clear text: pipe it into the command that restores it, never to a terminal."
    (cd "$COPY" && sha256sum --check --quiet --strict SHA256SUMS) >/dev/null 2>&1 ||
        die "the files do not match SHA256SUMS: the copy is damaged or incomplete."
    # Only what the sums cover: a file somebody added to the directory is not part of the copy.
    grep --quiet --line-regexp --extended-regexp "[0-9a-f]{64} [ *]$EXTRACT" "$COPY/SHA256SUMS" ||
        die "$EXTRACT is not among the files of SHA256SUMS."
    ensure_tools_image >&2
    decrypt "$COPY/manifiesto.txt.age" >/dev/null || die "this key does not open the copy."
    decrypt "$COPY/$EXTRACT" || die "$EXTRACT could not be decrypted."
    exit 0
fi

echo "== Copy"
# Before anything starts: the image that checks the encrypted fields.
JDK_IMAGE=$(jdk_image)
(cd "$COPY" && sha256sum --check --quiet --strict SHA256SUMS) >/dev/null 2>&1 ||
    die "the files do not match SHA256SUMS: the copy is damaged or incomplete."
echo "  ok   the files match their sums"
ensure_tools_image
MANIFEST=$(decrypt "$COPY/manifiesto.txt.age") || die "this key does not open the copy."
SET_NAME=$(sed -n 's/^copia=//p' <<<"$MANIFEST")
[[ "$SET_NAME" =~ $SET_PATTERN ]] || die "the manifest of the copy is not valid."
echo "  ok   the key opens it: copy $SET_NAME of $(sed -n 's/^proyecto=//p' <<<"$MANIFEST")"

echo "== Databases, into the disposable PostgreSQL ($RESTORE_PROJECT)"
STARTED=1
disposable_up
for db in "${DATABASES[@]}"; do
    decrypt "$COPY/$db.dump.age" | restore_database "$db" >/dev/null 2>&1 || die "$db could not be restored."
    expected=$(grep "^$db\." <<<"$MANIFEST" || true)
    actual=$(facts "$(disposable_container)" "$db" 2>/dev/null) || die "the restored $db could not be read."
    [[ -n "$expected" ]] || die "the manifest says nothing about $db."
    expect "$db restored and equal to the manifest" "$expected" "$actual"
    while IFS= read -r line; do echo "         $line"; done <<<"$actual"
done

echo "== Encrypted fields, with the keys from the password manager"
RESTORED=$(disposable_container)
VALUES=$(encrypted_values "$RESTORED") || die "the encrypted columns of the restored dentasoft could not be read."
FIELDS_CODE=0
check_fields "$JDK_IMAGE" "$VALUES" || FIELDS_CODE=$?
case "$FIELDS_CODE" in
    0) ;;
    3) die "the encrypted fields of the copy do not match these keys: they are not the keys of this copy, and without them its encrypted fields are lost." ;;
    2) die "the check of the encrypted fields got input it does not understand: the keys could not be checked." ;;
    *) die "the check of the encrypted fields failed (status $FIELDS_CODE). This says nothing about the keys: the check itself did not run." ;;
esac
if [[ -z "$VALUES" ]]; then
    echo "  --   the copy has no encrypted value yet: the keys are well formed, but nothing could be decrypted with them"
fi

echo "== Caddy's certificate authority"
# In one container: decrypt, read one file of the archive, and only its hash comes out.
# shellcheck disable=SC2016  # expanded by the bash of the container, not by this one
fingerprint=$(decrypt "$COPY/caddy-data.tar.age" bash -o pipefail -c \
    'age --decrypt --identity "$1" | tar --extract --to-stdout --file - "./$2" | sha256sum' \
    caddy "$IDENTITY" "$CA_CERTIFICATE" | cut -d' ' -f1) || die "Caddy's archive could not be read."
expect "root certificate equal to the manifest" "$(sed -n 's/^caddy\.raiz_sha256=//p' <<<"$MANIFEST")" "$fingerprint"
# shellcheck disable=SC2016  # expanded by the bash of the container, not by this one
keys=$(decrypt "$COPY/caddy-data.tar.age" bash -o pipefail -c \
    'age --decrypt --identity "$1" | tar --list --file - | grep --count --line-regexp --fixed-strings "./$2"' \
    caddy "$IDENTITY" "$CA_KEY") || die "Caddy's archive does not hold the authority's private key."
expect "the authority's private key is in the archive" 1 "$keys"

echo
echo "Restore verified: copy $SET_NAME, on $(now)."
if [[ "$KEEP" -eq 1 ]]; then
    echo "The disposable PostgreSQL is still running. Look at it with:"
    echo "  docker exec -it $(disposable_container) psql -U postgres -d dentasoft"
    echo "and remove it with: bash infra/staging/restaurar.sh --retirar"
fi
