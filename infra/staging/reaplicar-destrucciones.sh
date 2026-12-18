#!/usr/bin/env bash
# After a restore, destroys again the patients destroyed since the copy was made (M04-T08, ADR 0039).
#
# A restored copy brings back patients that were destroyed after it was made. Each destruction left a record in the
# document bucket, {clinic}/erasures/{erasure}.json (identifiers and dates, no personal data), which a restore of
# the database never touches. The backend signs each record: its last field is the HMAC-SHA256, with
# DENTASOFT_ERASURE_RECORD_KEY, of the record without it. Before anything is changed, this script reads every record
# and checks its signature; if one is not valid, or is not what the backend writes, it stops and changes nothing.
# Then it lists the patients it would destroy again, by identifier only, and with --aplicar asks to confirm by
# typing how many they are. For every record it then:
#   1. runs reapply_patient_destruction (V030) in the restored database, as dentasoft_owner: it deletes the patient's
#      rows, stores the erasure as destroyed and writes the audit entry PATIENT_DESTRUCTION_REAPPLIED. A destruction
#      the database already has is left as it is. The database refuses a record whose dates are not those of a real
#      destruction, and leaves alone a patient with an active legal hold in the restored copy (exit code 3 at the end);
#   2. deletes every object, every version included, under {clinic}/patients/{patient}/ in the bucket. A bucket that
#      keeps versions only adds a delete marker when a key is deleted: the content stays until its versions go.
# It is safe to run again: nothing is destroyed twice. It never writes a record, and never deletes one.
#
# Without --aplicar it only lists the records and what it would do. Run it with the application stopped, after the
# restore of the database and before starting the application again. Documentation:
# docs/operaciones/copias-y-monitorizacion.md#reaplicar-las-destrucciones-tras-una-restauración.
#
# It runs on the server of the environment, as a user of Docker: the database through the PostgreSQL container of the
# Compose project, and the bucket through the AWS CLI image of staging/imagenes.env on the project's internal storage
# network. The keys of the bucket are read from .env.staging and reach the AWS CLI through the environment of the
# process, never as an argument. The key of the records stays in this shell: the HMAC is computed with the builtin
# printf and `openssl dgst` over standard input, so it is never the argument of a process. No secret is ever printed.
#
# Usage:
#   bash infra/staging/reaplicar-destrucciones.sh                 checks and lists the records and what would be done
#   bash infra/staging/reaplicar-destrucciones.sh --aplicar       does it, after asking to confirm
#   bash infra/staging/reaplicar-destrucciones.sh [--aplicar] --fichero-env <path>
#
# Test hooks, for staging/probar-*.sh: DENTASOFT_REAPPLY_PSQL and DENTASOFT_REAPPLY_AWS replace the command that
# runs psql and the AWS CLI (words separated by spaces); a run that uses them says so.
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

readonly UUID_PATTERN='[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}'
readonly CLINIC_PREFIX_PATTERN="^($UUID_PATTERN)/\$"
readonly RECORD_KEY_PATTERN="^($UUID_PATTERN)/erasures/($UUID_PATTERN)\\.json\$"
# What the backend writes (S3PatientStorage): a flat JSON object of identifiers, dates and numbers. Nothing else
# goes into a SQL statement, and psql quotes it anyway.
readonly RECORD_PATTERN='^\{("[A-Za-z]+":("[A-Za-z0-9:._-]+"|[0-9]+),?)+\}$'
readonly PATIENT_PATTERN="\"patientId\":\"($UUID_PATTERN)\""
# The signature, last field of the record: what comes before it, closed, is what was signed.
readonly SIGNED_PATTERN='^(\{.*),"signature":"([0-9a-f]{64})"\}$'
# Versions in one request: S3 takes up to 1000.
readonly BATCH=400

APPLY=0
ENV_FILE="$INFRA/.env.staging"
BUCKET="" RECORD_KEY="" PSQL=() AWS=()

usage() {
    cat <<'EOF'
Usage: bash infra/staging/reaplicar-destrucciones.sh [--aplicar] [--fichero-env <path>]

  --aplicar        destroy again, in the restored database and in the bucket, what the records say, after
                   asking to confirm. Without it, only checks and lists the records and what it would do.
  --fichero-env    settings and secrets of the environment (default: infra/.env.staging); only the bucket, its
                   region, its two keys and the key of the records (DENTASOFT_ERASURE_RECORD_KEY) are read.

A record whose signature is not valid stops the run before anything is changed.
EOF
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        --aplicar)
            APPLY=1
            shift
            ;;
        --fichero-env)
            [[ $# -ge 2 ]] || die "$1 needs a value."
            ENV_FILE=$2
            shift 2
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

# configure: the bucket and the two commands. The keys go to the environment of the AWS CLI and nowhere else.
configure() {
    [[ -r "$ENV_FILE" ]] || die "$ENV_FILE cannot be read."
    BUCKET=$(setting "$ENV_FILE" DENTASOFT_S3_BUCKET | tr -d '\r')
    local region access secret
    region=$(setting "$ENV_FILE" DENTASOFT_S3_REGION | tr -d '\r')
    access=$(setting "$ENV_FILE" DENTASOFT_S3_ACCESS_KEY | tr -d '\r')
    secret=$(setting "$ENV_FILE" DENTASOFT_S3_SECRET_KEY | tr -d '\r')
    [[ -n "$BUCKET" && -n "$region" && -n "$access" && -n "$secret" ]] ||
        die "$ENV_FILE needs DENTASOFT_S3_BUCKET, DENTASOFT_S3_REGION, DENTASOFT_S3_ACCESS_KEY and DENTASOFT_S3_SECRET_KEY."
    export AWS_ACCESS_KEY_ID=$access AWS_SECRET_ACCESS_KEY=$secret AWS_DEFAULT_REGION=$region
    # Not exported: only this shell computes the signatures.
    RECORD_KEY=$(setting "$ENV_FILE" DENTASOFT_ERASURE_RECORD_KEY | tr -d '\r')
    [[ -n "$RECORD_KEY" ]] || die "$ENV_FILE needs DENTASOFT_ERASURE_RECORD_KEY, the key that signs the records."
    [[ "$RECORD_KEY" =~ ^[0-9a-fA-F]{64}$ ]] ||
        die "DENTASOFT_ERASURE_RECORD_KEY is not 64 hexadecimal digits: restore it from the password manager."
    command -v openssl >/dev/null || die "openssl is required."

    if [[ -n "${DENTASOFT_REAPPLY_PSQL:-}" || -n "${DENTASOFT_REAPPLY_AWS:-}" ]]; then
        note "test hooks in use: DENTASOFT_REAPPLY_PSQL / DENTASOFT_REAPPLY_AWS."
    fi
    if [[ -n "${DENTASOFT_REAPPLY_AWS:-}" ]]; then
        read -r -a AWS <<<"$DENTASOFT_REAPPLY_AWS"
    else
        command -v docker >/dev/null || die "docker is required."
        local image
        image=$(setting "$HERE/imagenes.env" AWS_CLI_IMAGE)
        [[ "$image" =~ @sha256:[0-9a-f]{64}$ ]] || die "AWS_CLI_IMAGE in staging/imagenes.env is not pinned by digest."
        # On the internal network where SeaweedFS is, with the keys from the environment of this process. Without
        # --interactive: the loops below read their own standard input, which a container must not take.
        AWS=(docker run --rm --network "${PROJECT}_storage" --env AWS_ACCESS_KEY_ID --env AWS_SECRET_ACCESS_KEY
            --env AWS_DEFAULT_REGION --cap-drop ALL --security-opt no-new-privileges:true "$image"
            --endpoint-url http://seaweedfs:8333)
    fi
    # Listing needs no database: without --aplicar the PostgreSQL does not even have to be running.
    [[ "$APPLY" -eq 1 ]] || return 0
    if [[ -n "${DENTASOFT_REAPPLY_PSQL:-}" ]]; then
        read -r -a PSQL <<<"$DENTASOFT_REAPPLY_PSQL"
    else
        command -v docker >/dev/null || die "docker is required."
        local postgres
        postgres=$(container_of "$PROJECT" postgres)
        [[ -n "$postgres" ]] || die "the PostgreSQL of the project $PROJECT is not running."
        # The owner of the schema, over the local socket of the container. The application's role cannot run it.
        PSQL=(docker exec --interactive "$postgres" psql --username dentasoft_owner --dbname dentasoft --no-password
            --no-psqlrc --quiet --tuples-only --no-align --set ON_ERROR_STOP=1)
    fi
}

# records: the keys of every record in the bucket, one per line: {clinic}/erasures/{erasure}.json. It fails, and says
# nothing, if the bucket cannot be listed: an empty list is never taken for a failed one.
records() {
    local clinics clinic keys key
    clinics=$("${AWS[@]}" s3api list-objects-v2 --bucket "$BUCKET" --delimiter / \
        --query 'CommonPrefixes[].Prefix' --output text </dev/null | tr '\t' '\n') || return 1
    while IFS= read -r clinic; do
        [[ "$clinic" =~ $CLINIC_PREFIX_PATTERN ]] || continue
        keys=$("${AWS[@]}" s3api list-objects-v2 --bucket "$BUCKET" --prefix "${clinic}erasures/" \
            --query 'Contents[].Key' --output text </dev/null | tr '\t' '\n') || return 1
        while IFS= read -r key; do
            if [[ "$key" =~ $RECORD_KEY_PATTERN ]]; then echo "$key"; fi
        done <<<"$keys"
    done <<<"$clinics"
    return 0
}

# hmac_sha256: the HMAC-SHA256 (RFC 2104) of standard input with RECORD_KEY, in lowercase hexadecimal. The key is
# padded to the 64 bytes of a SHA-256 block and mixed with ipad and opad here, with the builtin printf: openssl only
# hashes what it reads, and the key is never the argument of a process.
hmac_sha256() {
    local key ipad="" opad="" i byte hex
    key=$(printf '%-128s' "$RECORD_KEY")
    key=${key// /0}
    for ((i = 0; i < 128; i += 2)); do
        byte=$((16#${key:i:2}))
        printf -v hex '\\x%02x' $((byte ^ 0x36))
        ipad+=$hex
        printf -v hex '\\x%02x' $((byte ^ 0x5c))
        opad+=$hex
    done
    # shellcheck disable=SC2059 # the formats are the escaped bytes of the pads, built above
    { printf "$opad"; { printf "$ipad"; cat; } | openssl dgst -sha256 -binary; } | openssl dgst -sha256 -r | cut -c1-64
}

# check_record <clinic> <erasure> <record>: prints the patient and the record without its signature, separated by a
# space, if the record is what the backend writes for that key and its signature is valid. Otherwise prints why not.
check_record() {
    local clinic=$1 erasure=$2 record=$3 body signature expected
    [[ "$record" =~ $RECORD_PATTERN ]] || { echo "it is not what the backend writes"; return 1; }
    [[ "$record" =~ $SIGNED_PATTERN ]] || { echo "it has no signature"; return 1; }
    body="${BASH_REMATCH[1]}}" signature=${BASH_REMATCH[2]}
    [[ "$body" != *'"signature"'* ]] || { echo "it has more than one signature"; return 1; }
    expected=$(printf '%s' "$body" | hmac_sha256) || { echo "its signature could not be computed"; return 1; }
    [[ "$expected" =~ ^[0-9a-f]{64}$ ]] || { echo "its signature could not be computed"; return 1; }
    [[ "$signature" == "$expected" ]] || { echo "its signature is not valid"; return 1; }
    [[ "$body" == *"\"clinicId\":\"$clinic\""* && "$body" == *"\"erasureId\":\"$erasure\""* ]] ||
        { echo "it does not match its key"; return 1; }
    [[ "$body" =~ $PATIENT_PATTERN ]] || { echo "it has no patient"; return 1; }
    echo "${BASH_REMATCH[1]} $body"
}

# delete_versions <prefix>: every version and delete marker under the prefix, in batches. Prints how many. Every
# step is checked: a function that runs inside a command substitution does not stop at a failure by itself.
delete_versions() {
    local prefix=$1 listing key version batch="" in_batch=0 total=0
    listing=$("${AWS[@]}" s3api list-object-versions --bucket "$BUCKET" --prefix "$prefix" \
        --query '[Versions,DeleteMarkers][].[Key,VersionId]' --output text </dev/null) || return 1
    while IFS=$'\t' read -r key version; do
        [[ -n "$key" && "$key" != None ]] || continue
        # Only what is under the patient's prefix, whatever the storage says.
        [[ "$key" == "$prefix"* && "$key" =~ ^[A-Za-z0-9/._-]+$ && "$version" =~ ^[A-Za-z0-9._-]+$ ]] || {
            echo "ERROR: the storage listed an object outside $prefix: nothing else is deleted." >&2
            return 1
        }
        batch+="${batch:+,}{\"Key\":\"$key\",\"VersionId\":\"$version\"}"
        in_batch=$((in_batch + 1))
        total=$((total + 1))
        if [[ "$in_batch" -ge "$BATCH" ]]; then
            flush "$batch" || return 1
            batch="" in_batch=0
        fi
    done <<<"$listing"
    if [[ -n "$batch" ]]; then flush "$batch" || return 1; fi
    echo "$total"
}

# flush <objects>: deletes those versions. delete-objects answers 200 even when an object fails, so the errors it
# lists count as a failure too.
flush() {
    local answer
    answer=$("${AWS[@]}" s3api delete-objects --bucket "$BUCKET" --delete "{\"Objects\":[$1],\"Quiet\":true}" \
        --query 'Errors[].Key' --output text </dev/null) || return 1
    [[ -z "$answer" || "$answer" == None ]]
}

# reapply <clinic> <erasure> <patient> <record>: REAPPLIED, ALREADY_DONE (the database already had the destruction) or
# LEGAL_HOLD (the patient has an active legal hold in the restored copy: nothing is destroyed). The database refuses a
# record that does not name the clinic, erasure and patient given here, or whose dates are not those of a destruction.
reapply() {
    local result
    # Every value is a psql variable, quoted by psql as a literal: whatever it holds, it is never SQL.
    result=$(printf '%s\n' "SELECT reapply_patient_destruction(:'clinic'::uuid, :'erasure'::uuid, :'patient'::uuid, :'record'::jsonb);" |
        "${PSQL[@]}" --set "clinic=$1" --set "erasure=$2" --set "patient=$3" --set "record=$4" --file -) || return 1
    [[ "$result" == REAPPLIED || "$result" == ALREADY_DONE || "$result" == LEGAL_HOLD ]] || return 1
    echo "$result"
}

configure
echo "== Destruction records in the bucket"
KEYS=$(records) || die "the records could not be listed in the bucket: nothing was changed."
if [[ -z "$KEYS" ]]; then
    echo "  no record: nothing to reapply."
    exit 0
fi

# First every record is read and checked: one that is not valid stops everything before any change.
VERIFIED=() REJECTED=0
while IFS= read -r key; do
    [[ "$key" =~ $RECORD_KEY_PATTERN ]] || die "unexpected key in the list of records."
    clinic=${BASH_REMATCH[1]} erasure=${BASH_REMATCH[2]}
    record=$("${AWS[@]}" s3 cp "s3://$BUCKET/$key" - </dev/null) || die "the record $erasure could not be read."
    if checked=$(check_record "$clinic" "$erasure" "$record"); then
        VERIFIED+=("$clinic $erasure $checked")
    else
        REJECTED=$((REJECTED + 1))
        echo "  REJECTED       erasure $erasure, clinic $clinic: $checked" >&2
    fi
done <<<"$KEYS"
if [[ "$REJECTED" -gt 0 ]]; then
    die "$REJECTED record(s) rejected: nothing was changed. A record nobody signed with DENTASOFT_ERASURE_RECORD_KEY" \
        "is never reapplied: see docs/operaciones/copias-y-monitorizacion.md."
fi

COUNT=${#VERIFIED[@]}
echo "== Patients to destroy again (signatures checked)"
for entry in "${VERIFIED[@]}"; do
    read -r clinic erasure patient _ <<<"$entry"
    echo "  patient $patient, clinic $clinic, erasure $erasure"
done
echo
if [[ "$APPLY" -eq 0 ]]; then
    echo "$COUNT record(s). Nothing was changed: run it again with --aplicar to destroy them again."
    exit 0
fi

# Nothing is destroyed without a person confirming it, with the count: an answer typed by habit does not do.
printf 'Type %s, the number of patients above, to destroy them again: ' "$COUNT"
ANSWER=""
IFS= read -r ANSWER || true
ANSWER=${ANSWER%$'\r'}
echo
[[ "$ANSWER" == "$COUNT" ]] || die "not confirmed: nothing was changed."

DESTROYED=0 OBJECTS=0 HELD=0
for entry in "${VERIFIED[@]}"; do
    read -r clinic erasure patient record <<<"$entry"
    done_now=$(reapply "$clinic" "$erasure" "$patient" "$record") ||
        die "the database refused or could not reapply the erasure $erasure."
    if [[ "$done_now" == LEGAL_HOLD ]]; then
        HELD=$((HELD + 1))
        echo "  LEGAL HOLD     erasure $erasure, clinic $clinic, patient $patient: nothing was destroyed; check it with the clinic"
        continue
    fi
    removed=$(delete_versions "$clinic/patients/$patient/") || die "the objects of the erasure $erasure could not be deleted."
    OBJECTS=$((OBJECTS + removed))
    if [[ "$done_now" == REAPPLIED ]]; then
        DESTROYED=$((DESTROYED + 1))
        echo "  reapplied      erasure $erasure, clinic $clinic, patient $patient ($removed objects deleted)"
    else
        echo "  already done   erasure $erasure, clinic $clinic, patient $patient ($removed objects deleted)"
    fi
done

echo
echo "$COUNT record(s): $DESTROYED reapplied in the database, $OBJECTS object versions deleted, on $(now)."
if [[ "$HELD" -gt 0 ]]; then
    echo "$HELD patient(s) under an active legal hold were not destroyed: see docs/operaciones/copias-y-monitorizacion.md."
    exit 3
fi
