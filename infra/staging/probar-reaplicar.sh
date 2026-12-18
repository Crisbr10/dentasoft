#!/usr/bin/env bash
# Tests of reaplicar-destrucciones.sh (M04-T08, ADR 0039): it checks the signature of every destruction record
# before changing anything, refuses the run when one is not valid, lists the patients by identifier and destroys
# them again only after the count is typed back.
#
# Nothing here needs Docker: the bucket is a directory served by a fake AWS CLI, and the database a fake psql that
# writes down what it was asked and answers REAPPLIED, or what FAKE_PSQL_ANSWERS says for the patient. Both go in through the test hooks of the script
# (DENTASOFT_REAPPLY_AWS, DENTASOFT_REAPPLY_PSQL). The records are signed here with `openssl dgst -hmac`, an
# implementation other than the script's, and one of them is the vector the backend checks too
# (ErasureRecordSignatureTests), so the backend and the script cannot drift apart.
#
#   bash infra/staging/probar-reaplicar.sh
set -euo pipefail
export LC_ALL=C LANG=C

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
readonly SCRIPT="$HERE/reaplicar-destrucciones.sh"

PASSED=0
OUTPUT=""
CODE=0

step() { printf '\n--- %s\n' "$*"; }
pass() {
    PASSED=$((PASSED + 1))
    echo "  pass  $*"
}
fail() {
    echo "  FAIL  $*" >&2
    if [[ -n "$OUTPUT" ]]; then
        echo "  last output of the script:" >&2
        printf '%s\n' "$OUTPUT" | sed 's/^/    | /' >&2
    fi
    exit 1
}
expect_ok() {
    [[ "$CODE" -eq 0 ]] || fail "$1: exit status $CODE"
    pass "$1"
}
# expect_refused <what> <text the output must contain>
expect_refused() {
    [[ "$CODE" -ne 0 ]] || fail "$1: the script ended with status 0"
    [[ "$OUTPUT" == *"$2"* ]] || fail "$1: the output does not say '$2'"
    pass "refused: $1"
}
expect_output() {
    [[ "$OUTPUT" == *"$2"* ]] || fail "$1: the output does not say '$2'"
    pass "$1"
}
expect_no_output() {
    [[ "$OUTPUT" != *"$2"* ]] || fail "$1: the output says '$2'"
    pass "$1"
}

command -v openssl >/dev/null || fail "openssl is required"
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
readonly BUCKET_DIR="$WORK/bucket" LOG="$WORK/calls.log" ENV_FILE="$WORK/env"

# The key of the vector of ErasureRecordSignatureTests, and another one.
readonly KEY=0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e
readonly OTHER_KEY=3636363636363636363636363636363636363636363636363636363636363636
readonly BUCKET=dentasoft-test-documents

# The fake AWS CLI: the bucket is the directory BUCKET_DIR, keys are paths under it. Only what the script calls.
cat >"$WORK/aws.sh" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
root=$FAKE_BUCKET_DIR
echo "aws $*" >>"$FAKE_LOG"
case "$1 $2" in
    "s3 cp")
        cat "$root/${3#s3://*/}"
        ;;
    "s3api list-objects-v2")
        prefix="" delimiter=0
        shift 2
        while [[ $# -gt 0 ]]; do
            case $1 in
                --prefix) prefix=$2; shift 2 ;;
                --delimiter) delimiter=1; shift 2 ;;
                *) shift ;;
            esac
        done
        if [[ "$delimiter" -eq 1 ]]; then
            (cd "$root" && for d in */; do [[ -d "$d" ]] && printf '%s\t' "$d"; done; echo)
        else
            (cd "$root" && find "$prefix" -type f 2>/dev/null | sort | tr '\n' '\t'; echo)
        fi
        ;;
    "s3api list-object-versions")
        prefix=""
        shift 2
        while [[ $# -gt 0 ]]; do
            case $1 in
                --prefix) prefix=$2; shift 2 ;;
                *) shift ;;
            esac
        done
        (cd "$root" && find "$prefix" -type f 2>/dev/null | sort | sed 's/$/\tv1/')
        ;;
    "s3api delete-objects")
        echo None
        ;;
    *)
        echo "fake aws: unexpected call $*" >&2
        exit 2
        ;;
esac
EOF
# The fake psql: writes down the record it is given and answers REAPPLIED, or the answer FAKE_PSQL_ANSWERS gives
# to the patient (lines "<patient> <answer>"); the answer FAIL is a refusal of the database.
cat >"$WORK/psql.sh" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
cat >/dev/null
for argument in "$@"; do
    case $argument in
        record=*) echo "psql $argument" >>"$FAKE_LOG" ;;
    esac
done
answer=REAPPLIED
if [[ -n "${FAKE_PSQL_ANSWERS:-}" ]]; then
    while read -r patient given; do
        [[ "$*" == *"$patient"* ]] && answer=$given
    done <"$FAKE_PSQL_ANSWERS"
fi
if [[ "$answer" == FAIL ]]; then
    echo "ERROR:  the restored copy contradicts the destruction record" >&2
    exit 1
fi
echo "$answer"
EOF
export FAKE_BUCKET_DIR=$BUCKET_DIR FAKE_LOG=$LOG
export DENTASOFT_REAPPLY_AWS="bash $WORK/aws.sh" DENTASOFT_REAPPLY_PSQL="bash $WORK/psql.sh"

# environment <record key>: the env file the script reads.
environment() {
    printf '%s\n' "DENTASOFT_S3_BUCKET=$BUCKET" DENTASOFT_S3_REGION=us-east-1 DENTASOFT_S3_ACCESS_KEY=test-access \
        DENTASOFT_S3_SECRET_KEY=test-secret "DENTASOFT_ERASURE_RECORD_KEY=$1" >"$ENV_FILE"
}
# body <n>: a record as the backend writes it, without its signature, for clinic, erasure and patient numbered n.
id() { printf '0190d1a2-0000-7000-8000-%012d' "$1"; }
body() {
    local n=$1
    printf '{"erasureId":"%s","clinicId":"%s","patientId":"%s","legalBasis":"RETENTION_EXPIRED","lastCareDate":"2010-03-01","retentionYears":15,"eligibleFrom":"2025-03-01","blockedAt":"2026-06-01T09:30:00.123456Z","blockedBy":"%s","blockingMonths":6,"destroyedAt":"2026-12-18T10:15:30.654321Z","destroyedBy":"%s"}' \
        "$(id $((n * 10 + 1)))" "$(id $((n * 10 + 2)))" "$(id $((n * 10 + 3)))" "$(id $((n * 10 + 4)))" "$(id $((n * 10 + 5)))"
}
# sign <key> <body>: the body with its signature as last field, signed by openssl.
sign() {
    local signature
    signature=$(printf '%s' "$2" | openssl dgst -sha256 -mac HMAC -macopt "hexkey:$1" -r | cut -c1-64)
    printf '%s,"signature":"%s"}' "${2%\}}" "$signature"
}
# store <n> <content>: the record of erasure n in the fake bucket, and one document of its patient.
store() {
    local n=$1 clinic erasure patient
    clinic=$(id $((n * 10 + 2))) erasure=$(id $((n * 10 + 1))) patient=$(id $((n * 10 + 3)))
    mkdir -p "$BUCKET_DIR/$clinic/erasures" "$BUCKET_DIR/$clinic/patients/$patient"
    printf '%s' "$2" >"$BUCKET_DIR/$clinic/erasures/$erasure.json"
    echo "document" >"$BUCKET_DIR/$clinic/patients/$patient/document"
}
reset_bucket() {
    rm -rf "$BUCKET_DIR"
    mkdir -p "$BUCKET_DIR"
    : >"$LOG"
}
# run_script <answer> <arguments...>: the script with the answer on its standard input.
run_script() {
    local answer=$1
    shift
    CODE=0
    OUTPUT=$(printf '%s\n' "$answer" | bash "$SCRIPT" --fichero-env "$ENV_FILE" "$@" 2>&1) || CODE=$?
}
nothing_changed() {
    ! grep -q '^psql \|delete-objects' "$LOG" || fail "$1: the script changed something"
    pass "$1"
}

step "The vector of the backend"
reset_bucket
environment "$KEY"
# ErasureRecordSignatureTests.VECTOR_RECORD, byte for byte: clinic 2, erasure 1, patient 3.
VECTOR='{"erasureId":"0190d1a2-0000-7000-8000-000000000001","clinicId":"0190d1a2-0000-7000-8000-000000000002","patientId":"0190d1a2-0000-7000-8000-000000000003","legalBasis":"RETENTION_EXPIRED","lastCareDate":"2010-03-01","retentionYears":15,"eligibleFrom":"2025-03-01","blockedAt":"2026-06-01T09:30:00.123456Z","blockedBy":"0190d1a2-0000-7000-8000-000000000004","blockingMonths":6,"destroyedAt":"2026-12-18T10:15:30.654321Z","destroyedBy":"0190d1a2-0000-7000-8000-000000000005","signature":"f6ed1e43fdc336cf43096d84e2ddf58b119389d84799064d5274f58945feb90f"}'
store 0 "$VECTOR"
run_script ""
expect_ok "the record signed by the backend is accepted"
expect_output "it lists the patient of the record" "patient $(id 3), clinic $(id 2), erasure $(id 1)"
expect_output "without --aplicar it changes nothing" "Nothing was changed"
nothing_changed "listing does not reapply"
expect_no_output "listing does not ask to confirm" "Type 1"

step "Signed records are listed by identifier and reapplied after the count is typed"
reset_bucket
environment "$OTHER_KEY"
store 1 "$(sign "$OTHER_KEY" "$(body 1)")"
store 2 "$(sign "$OTHER_KEY" "$(body 2)")"
run_script "1" --aplicar
expect_refused "a wrong count" "not confirmed: nothing was changed"
expect_output "it lists both patients before asking" "patient $(id 23), clinic $(id 22)"
nothing_changed "a wrong count changes nothing"
run_script "si" --aplicar
expect_refused "an answer that is not the count" "not confirmed: nothing was changed"
nothing_changed "an answer that is not the count changes nothing"
run_script "" --aplicar
expect_refused "no answer" "not confirmed: nothing was changed"
nothing_changed "no answer changes nothing"
run_script "2" --aplicar
expect_ok "the count confirms"
expect_output "it asks with the count" "Type 2, the number of patients above"
expect_output "both are reapplied" "2 record(s): 2 reapplied in the database, 2 object versions deleted"
[[ "$(grep -c '^psql ' "$LOG")" -eq 2 ]] || fail "the database was not asked once per record"
pass "the database is asked once per record"
grep -qF "psql record=$(body 1)" "$LOG" || fail "the database did not receive the record without its signature"
pass "the database receives the record without its signature"
expect_no_output "the output shows no date of the records" "2010-03-01"

step "What the database answers for each patient"
reset_bucket
environment "$OTHER_KEY"
for n in 1 2 3; do store "$n" "$(sign "$OTHER_KEY" "$(body "$n")")"; done
export FAKE_PSQL_ANSWERS="$WORK/answers"
printf '%s LEGAL_HOLD\n%s ALREADY_DONE\n' "$(id 23)" "$(id 33)" >"$FAKE_PSQL_ANSWERS"
run_script "3" --aplicar
[[ "$CODE" -eq 3 ]] || fail "a patient under a legal hold: exit status $CODE, not 3"
pass "a patient under a legal hold ends the run with status 3"
expect_output "it names the patient under a legal hold" "LEGAL HOLD     erasure $(id 21), clinic $(id 22), patient $(id 23)"
! grep -q "prefix $(id 22)/patients/$(id 23)/" "$LOG" || fail "the objects of the patient under a legal hold were listed to delete"
pass "the objects of the patient under a legal hold are not touched"
expect_output "a destruction the copy already had" "already done   erasure $(id 31), clinic $(id 32), patient $(id 33)"
grep -q "prefix $(id 32)/patients/$(id 33)/" "$LOG" || fail "the objects of a destruction already done were not deleted"
pass "the objects of a destruction already done are deleted too"
expect_output "the summary counts each answer" "3 record(s): 1 reapplied in the database, 2 object versions deleted"
expect_output "the summary names the patients held" "1 patient(s) under an active legal hold were not destroyed"

reset_bucket
for n in 1 2; do store "$n" "$(sign "$OTHER_KEY" "$(body "$n")")"; done
printf '%s FAIL\n' "$(id 23)" >"$FAKE_PSQL_ANSWERS"
run_script "2" --aplicar
expect_refused "a refusal of the database" "the database refused or could not reapply the erasure $(id 21)"
expect_no_output "the refusal of the database stops before the next record" "reapplied      erasure $(id 21)"
! grep -q "prefix $(id 22)/patients/$(id 23)/" "$LOG" || fail "the objects of a refused record were listed to delete"
pass "the objects of a refused record are not touched"
unset FAKE_PSQL_ANSWERS

step "One record that is not valid stops everything before any change"
for case in tampered unsigned other-key two-signatures not-its-key; do
    reset_bucket
    environment "$OTHER_KEY"
    store 1 "$(sign "$OTHER_KEY" "$(body 1)")"
    case $case in
        tampered) bad=$(sign "$OTHER_KEY" "$(body 2)" | sed 's/"retentionYears":15/"retentionYears":16/') ;;
        unsigned) bad=$(body 2) ;;
        other-key) bad=$(sign "$KEY" "$(body 2)") ;;
        two-signatures)
            signed=$(sign "$OTHER_KEY" "$(body 2)")
            bad=$(sign "$OTHER_KEY" "${signed%\}},\"x\":1}")
            ;;
        # A valid record of erasure 2, stored under the key of erasure 3.
        not-its-key) bad=$(sign "$OTHER_KEY" "$(body 2)") ;;
    esac
    if [[ "$case" == not-its-key ]]; then
        mkdir -p "$BUCKET_DIR/$(id 22)/erasures"
        printf '%s' "$bad" >"$BUCKET_DIR/$(id 22)/erasures/$(id 31).json"
    else
        store 2 "$bad"
    fi
    run_script "2" --aplicar
    expect_refused "a record $case" "1 record(s) rejected: nothing was changed"
    expect_output "it names the rejected record ($case)" "REJECTED       erasure"
    nothing_changed "a record $case: not even the valid one is reapplied"
    expect_no_output "a record $case: nothing is asked" "Type "
done

step "The key of the records"
reset_bucket
store 1 "$(sign "$OTHER_KEY" "$(body 1)")"
printf '%s\n' "DENTASOFT_S3_BUCKET=$BUCKET" DENTASOFT_S3_REGION=us-east-1 DENTASOFT_S3_ACCESS_KEY=test-access \
    DENTASOFT_S3_SECRET_KEY=test-secret >"$ENV_FILE"
run_script ""
expect_refused "an env file without the key" "needs DENTASOFT_ERASURE_RECORD_KEY"
environment "clave-que-no-se-muestra"
run_script ""
expect_refused "a malformed key" "DENTASOFT_ERASURE_RECORD_KEY is not 64 hexadecimal digits"
expect_no_output "the malformed key is not shown" "clave-que-no-se-muestra"
environment "$OTHER_KEY"
run_script ""
expect_no_output "the key is never shown" "$OTHER_KEY"
! grep -qF "$OTHER_KEY" "$LOG" || fail "the key reached the arguments of the AWS CLI or psql"
pass "the key never reaches the arguments of the AWS CLI nor psql"

echo
echo "$PASSED checks passed."
