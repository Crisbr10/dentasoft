#!/usr/bin/env bash
# Tests of the backups of the test environment (M03-T06, ADR 0025): copias.sh and restaurar.sh against real
# containers. Nothing is faked but curl: a PostgreSQL stands in for the environment's, with a table under forced
# row level security, and a volume stands in for Caddy's.
#
# It needs Docker and nothing else: it builds a small Ubuntu image with the Docker client and runs itself inside
# it with the Docker socket, so it runs the same on the CI and from Git Bash on Windows.
#
#   bash infra/staging/probar-copias.sh
#
# Everything it creates (two Compose projects, one volume, their containers) carries the identifier of the run
# in its name and is removed at the end, also when a check fails.
set -euo pipefail
export MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL='*'

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
readonly IMAGE=dentasoft-probar-copias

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
run() {
    CODE=0
    OUTPUT=$("$@" 2>&1) || CODE=$?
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
# same <what> <actual> <expected>
same() {
    [[ "$2" == "$3" ]] || fail "$1: got '$2', expected '$3'"
    pass "$1"
}
# check <what> <command...>
check() {
    local what=$1
    shift
    "$@" || fail "$what"
    pass "$what"
}

# ---------------------------------------------------------------------------------------------------------------
# Outside: builds the test image and runs this same script inside it, with the Docker socket.
# ---------------------------------------------------------------------------------------------------------------
if [[ "${1:-}" != --dentro ]]; then
    # A Windows path for Docker Desktop when the test runs from Git Bash.
    REPO=$(cd "$HERE/../.." && { pwd -W 2>/dev/null || pwd; })
    step "Test image"
    # Ubuntu 24.04 as on the server (GNU tools, flock and mountpoint from util-linux), and the Docker client with
    # Compose and Buildx from Docker's own image. By tag: these images are only used by this test.
    docker build -q -t "$IMAGE" - >/dev/null <<'EOF'
FROM docker:28-cli AS docker
FROM ubuntu:24.04
RUN apt-get update \
    && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends ca-certificates openssl jq \
    && rm -rf /var/lib/apt/lists/*
COPY --from=docker /usr/local/bin/docker /usr/local/bin/docker
COPY --from=docker /usr/local/libexec/docker/cli-plugins /usr/local/libexec/docker/cli-plugins
EOF
    pass "image built"
    # /mnt/copias is its own mount: copias.sh refuses a destination that is not on one.
    docker run --rm --user root --tmpfs /mnt/copias \
        -v /var/run/docker.sock:/var/run/docker.sock -v "$REPO:/src:ro" \
        "$IMAGE" bash /src/infra/staging/probar-copias.sh --dentro
    exit 0
fi

# ---------------------------------------------------------------------------------------------------------------
# Inside the container.
# ---------------------------------------------------------------------------------------------------------------
readonly INFRA=/src/infra
readonly WORK=/work
readonly DESTINATION=/mnt/copias/destino
RUN_ID=p$(head -c 4 /dev/urandom | od -An -tx1 | tr -d ' \n')
readonly RUN_ID
# The project that stands in for the environment, and the disposable one of this run.
readonly SOURCE=dentasoft-copias-prueba-$RUN_ID
readonly RESTORE=dentasoft-restauracion-$RUN_ID
readonly MONITOR=dentasoft-monitor-prueba-$RUN_ID
# Made up on every run: nothing that looks like a secret is in Git. The first is a row of a table, the second the
# private key of the authority, the others the secret part of the signal URLs.
random() { head -c 12 /dev/urandom | od -An -tx1 | tr -d ' \n'; }
ROW_MARKER=fila-$(random)
CA_KEY_MARKER=clave-$(random)
HC_HEARTBEAT=$(random) HC_BACKUP=$(random) HC_RESTORE_TEST=$(random)
readonly ROW_MARKER CA_KEY_MARKER HC_HEARTBEAT HC_BACKUP HC_RESTORE_TEST

export DENTASOFT_BACKUP_PROJECT=$SOURCE DENTASOFT_RESTORE_PROJECT=$RESTORE
export DENTASOFT_BACKUP_CONFIG=$WORK/copias.env DENTASOFT_BACKUP_SIGNALS=$WORK/avisos.env
# A port of the machine for Uptime Kuma that the real one (3001) does not use.
export DENTASOFT_MONITOR_PROJECT=$MONITOR MONITOR_PORT=$((20000 + RANDOM % 20000))

copias() { PATH="$WORK/bin:$PATH" bash "$INFRA/staging/copias.sh" "$@"; }
monitor() { bash "$INFRA/staging/monitor.sh" "$@"; }
latido() { PATH="$WORK/bin:$PATH" bash "$INFRA/staging/latido.sh" "$@"; }
restaurar() { bash "$INFRA/staging/restaurar.sh" "$@"; }
# An invented encrypted value, with the test-only keys that encrypted it (RestoreDrillCheckTests keeps it valid).
vector() { sed -n "s/^$1=//p" "$INFRA/staging/copias/campo-cifrado-de-prueba.txt"; }
# write_field_keys <file> <field keys> <blind index key>: like the lines of the password manager.
write_field_keys() {
    (umask 077 && printf '%s\n' "DENTASOFT_OTHER=1" "DENTASOFT_CRYPTO_FIELD_KEYS=$2" \
        "DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY=1" "DENTASOFT_CRYPTO_BLIND_INDEX_KEY=$3" >"$1")
}
source_compose() {
    (cd "$INFRA" && POSTGRES_IMAGE=$POSTGRES_IMAGE RESTORE_PASSWORD=$(random) \
        docker compose --project-name "$SOURCE" --file compose.restauracion.yml "$@")
}
source_psql() { docker exec -i "$SOURCE_PG" psql -U postgres -X -q -At -v ON_ERROR_STOP=1 "$@"; }
containers_of() { docker ps -a -q --filter "label=com.docker.compose.project=$1"; }
sets() { find "$DESTINATION" -mindepth 1 -maxdepth 1 -type d -printf '%f\n' | sort; }
newest_set() { sets | tail -n 1; }
# no_secret <what>: no signal URL, row or private key of the authority in the last output or in the record.
no_secret() {
    local secret
    for secret in "$HC_HEARTBEAT" "$HC_BACKUP" "$HC_RESTORE_TEST" "$ROW_MARKER" "$CA_KEY_MARKER"; do
        if [[ "$OUTPUT" == *"$secret"* ]]; then
            OUTPUT=""
            fail "$1: the output shows a secret"
        fi
        ! grep -q -F -e "$secret" "$WORK/estado/copias.log" 2>/dev/null || fail "$1: the record holds a secret"
    done
    pass "$1: no secret in the output or in the record"
}
# write_config [KEY=value...]: the settings of copias.sh, with overrides.
write_config() {
    {
        echo "DENTASOFT_BACKUP_DESTINATION=$DESTINATION"
        echo "DENTASOFT_BACKUP_MOUNT=/mnt/copias"
        echo "DENTASOFT_BACKUP_RECIPIENT=$RECIPIENT"
        echo "DENTASOFT_BACKUP_STATE=$WORK/estado"
        echo "DENTASOFT_BACKUP_LOCK=$WORK/candado"
        printf '%s\n' "$@"
    } >"$WORK/copias.env"
}

cleanup() {
    local code=$?
    trap - EXIT
    for project in "$SOURCE" "$RESTORE" "$MONITOR"; do
        ids=$(containers_of "$project")
        # shellcheck disable=SC2086  # a list of container identifiers
        [[ -z "$ids" ]] || docker rm -f -v $ids >/dev/null 2>&1 || true
        docker network ls -q --filter "label=com.docker.compose.project=$project" | xargs -r docker network rm >/dev/null 2>&1 || true
    done
    docker volume rm -f "${SOURCE}_caddy-data" "${MONITOR}_ca" "${MONITOR}_uptime-kuma-data" >/dev/null 2>&1 || true
    exit "$code"
}
trap cleanup EXIT

step "The stand-in for the environment"
mkdir -p "$WORK/bin" "$WORK/estado" "$DESTINATION"
chmod 750 "$DESTINATION"
# curl is the only fake: it keeps what it was given, to prove where the signal URLs travel.
cat >"$WORK/bin/curl" <<EOF
#!/usr/bin/env bash
printf '%s\n' "\$*" >>$WORK/curl.argumentos
cat >>$WORK/curl.entrada
EOF
chmod 755 "$WORK/bin/curl"
(umask 077 && cat >"$WORK/avisos.env" <<EOF
DENTASOFT_HC_HEARTBEAT_URL=https://hc.test/ping/$HC_HEARTBEAT
DENTASOFT_HC_BACKUP_URL=https://hc.test/ping/$HC_BACKUP
DENTASOFT_HC_RESTORE_TEST_URL=https://hc.test/ping/$HC_RESTORE_TEST
EOF
)

# The tools image, built the way the scripts build it, and a key pair of this run.
HERE_STAGING=$INFRA/staging
# shellcheck disable=SC2016  # expanded by the bash that sources the library
TOOLS_IMAGE=$(env HERE="$HERE_STAGING" INFRA="$INFRA" bash -c 'set -euo pipefail; source "$HERE/copias-comun.sh"; ensure_tools_image >&2; echo "$TOOLS_IMAGE"')
POSTGRES_IMAGE=$(sed -n 's/^POSTGRES_IMAGE=//p' "$INFRA/staging/imagenes.env")
(umask 077 && docker run --rm "$TOOLS_IMAGE" age-keygen 2>/dev/null >"$WORK/clave.txt")
(umask 077 && docker run --rm "$TOOLS_IMAGE" age-keygen 2>/dev/null >"$WORK/otra-clave.txt")
RECIPIENT=$(sed -n 's/^# public key: //p' "$WORK/clave.txt")
[[ "$RECIPIENT" == age1* ]] || fail "age-keygen did not write a key"
pass "tools image built, with age $(docker run --rm "$TOOLS_IMAGE" age --version)"
write_config

source_compose up --detach --wait --quiet-pull >/dev/null 2>&1 || fail "the stand-in PostgreSQL did not start"
SOURCE_PG=$(docker ps -q --filter "label=com.docker.compose.project=$SOURCE" --filter label=com.docker.compose.service=postgres)
for script in "$INFRA"/postgres/init/*.sh; do
    docker exec -i "$SOURCE_PG" bash -s <"$script" >/dev/null
done
source_psql -d dentasoft <<SQL
SET ROLE dentasoft_owner;
CREATE TABLE flyway_schema_history (installed_rank int PRIMARY KEY, version varchar(50), success boolean NOT NULL);
INSERT INTO flyway_schema_history VALUES (1, '001', true), (2, '002', true);
CREATE TABLE paciente_de_prueba (id int PRIMARY KEY, tenant_id uuid NOT NULL, nombre text NOT NULL);
CREATE INDEX paciente_de_prueba_tenant ON paciente_de_prueba (tenant_id, id);
ALTER TABLE paciente_de_prueba ENABLE ROW LEVEL SECURITY;
ALTER TABLE paciente_de_prueba FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON paciente_de_prueba
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
GRANT SELECT ON paciente_de_prueba TO dentasoft_app;
-- Like the patient table of V016: an encrypted column and its blind index.
CREATE TABLE patient (id int PRIMARY KEY, tenant_id uuid NOT NULL, national_id text, national_id_hash char(64));
CREATE INDEX patient_tenant ON patient (tenant_id, id);
ALTER TABLE patient ENABLE ROW LEVEL SECURITY;
ALTER TABLE patient FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON patient
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
RESET ROLE;
INSERT INTO paciente_de_prueba VALUES (1, gen_random_uuid(), '$ROW_MARKER');
INSERT INTO patient VALUES (1, '$(vector clinica)', '$(vector cifrado)', '$(vector indice)'),
    (2, '$(vector clinica)', '$(vector cifrado_v2)', '$(vector indice_v2)');
SQL
# After a rotation: version 2 is active, version 1 still reads the older row.
write_field_keys "$WORK/claves-cifrado.env" "$(vector clave_campos_rotadas)" "$(vector clave_indice)"
source_psql -d keycloak <<'SQL'
SET ROLE keycloak;
CREATE TABLE realm (id varchar(36) PRIMARY KEY, name varchar(255));
INSERT INTO realm VALUES ('r1', 'master'), ('r2', 'dentasoft');
SQL
# The owner of the table cannot read its rows: pg_dump as that role would fail or copy nothing.
same "the table is under forced row level security" \
    "$(source_psql -d dentasoft -c "SET ROLE dentasoft_owner; SELECT count(*) FROM paciente_de_prueba")" 0
docker volume create "${SOURCE}_caddy-data" >/dev/null
docker run --rm -i --user 0:0 -v "${SOURCE}_caddy-data:/data" "$TOOLS_IMAGE" bash -c '
    set -e; umask 077; mkdir -p /data/caddy/pki/authorities/local /data/caddy/certificates
    echo "certificado raiz de prueba" >/data/caddy/pki/authorities/local/root.crt
    cat >/data/caddy/pki/authorities/local/root.key
    chown -R 1000:1000 /data/caddy/certificates' <<<"$CA_KEY_MARKER"
pass "PostgreSQL with both databases and a volume like Caddy's"
FACTS_BEFORE=$(source_psql -d dentasoft -c "SELECT count(*) FROM paciente_de_prueba")

# ---------------------------------------------------------------------------------------------------------------
step "copiar"
run copias copiar
expect_ok "a copy is made"
SET=$(newest_set)
[[ "$SET" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{6}Z$ ]] || fail "the copy has no directory named after its second"
same "the copy has its five files and nothing else" "$(find "$DESTINATION/$SET" -mindepth 1 -printf '%f\n' | sort | tr '\n' ' ')" \
    "SHA256SUMS caddy-data.tar.age dentasoft.dump.age keycloak.dump.age manifiesto.txt.age "
for file in "$DESTINATION/$SET"/*.age; do
    [[ "$(head -c 21 "$file")" == age-encryption.org/v1 ]] || fail "$(basename "$file") is not an age file"
done
pass "every file is an age file"
check "no clear text in the destination or in the state" \
    bash -c "! grep -r -a -q -F -e '$ROW_MARKER' -e '$CA_KEY_MARKER' -e PGDMP /mnt/copias $WORK/estado"
same "nothing is left half written" "$(find "$DESTINATION" -name '.en-curso-*' | wc -l)" 0
same "the copy is closed to other users" "$(stat -c %a "$DESTINATION/$SET" "$DESTINATION/$SET/dentasoft.dump.age" | tr '\n' ' ')" "750 640 "
check "the record says ok" grep -q " operacion=copia copia=$SET resultado=ok " "$WORK/estado/copias.log"
no_secret "copiar"
check "the signals say start and success" bash -c \
    "grep -q -x -F 'url = \"https://hc.test/ping/$HC_BACKUP/start\"' $WORK/curl.entrada && grep -q -x -F 'url = \"https://hc.test/ping/$HC_BACKUP\"' $WORK/curl.entrada"
check "no signal URL is an argument of curl" bash -c "! grep -q -F -e hc.test -e '$HC_BACKUP' $WORK/curl.argumentos"
# Two copies in the same second: the restore test asks for a copy of its own, which can start in the second the
# previous one ended (#201). The name of a copy is its second, so date first gives the name of the previous copy.
cat >"$WORK/bin/date" <<EOF
#!/usr/bin/env bash
if [[ "\$*" == "-u +%Y-%m-%dT%H%M%SZ" && -f $WORK/segundo-ocupado ]]; then
    cat $WORK/segundo-ocupado
    rm -f $WORK/segundo-ocupado
    exit 0
fi
exec $(command -v date) "\$@"
EOF
chmod 755 "$WORK/bin/date"
printf '%s\n' "$SET" >"$WORK/segundo-ocupado"
run copias copiar
rm -f "$WORK/bin/date"
expect_ok "a copy that starts in the second of the previous one"
check "it was offered the name of the previous copy" test ! -e "$WORK/segundo-ocupado"
NEXT=$(newest_set)
[[ "$NEXT" > "$SET" ]] || fail "the copy did not take a later second than the previous one"
pass "it takes a later second"
check "the record says ok" grep -q " operacion=copia copia=$NEXT resultado=ok " "$WORK/estado/copias.log"

step "copiar: what it refuses"
write_config "DENTASOFT_BACKUP_RECIPIENT=AGE-SECRET-KEY-1NOTAPUBLICKEY"
run copias copiar
expect_refused "a recipient that is not a public key" "must be an age public key"
write_config "DENTASOFT_BACKUP_MOUNT=$WORK" "DENTASOFT_BACKUP_DESTINATION=$WORK/fuera"
mkdir -p "$WORK/fuera"
: >"$WORK/curl.entrada"
run copias copiar
expect_refused "a destination whose disk is not mounted" "is not mounted"
same "and nothing is written there" "$(find "$WORK/fuera" -mindepth 1 | wc -l)" 0
# A run that fails on its settings is a failed run like any other: in the record, and signalled.
same "a copy refused for its settings is in the record" \
    "$(grep -c ' operacion=copia .* resultado=fallo detalle=".*is not mounted' "$WORK/estado/copias.log")" 1
check "and it is signalled as a failure" grep -q -x -F "url = \"https://hc.test/ping/$HC_BACKUP/fail\"" "$WORK/curl.entrada"
# A PostgreSQL that is still starting is waited for; one that never answers fails the copy.
write_config DENTASOFT_BACKUP_WAIT_SECONDS=20
docker pause "$SOURCE_PG" >/dev/null
(sleep 6 && docker unpause "$SOURCE_PG" >/dev/null) &
run copias copiar
wait
expect_ok "a copy waits for a PostgreSQL that is starting"
write_config DENTASOFT_BACKUP_WAIT_SECONDS=1
docker pause "$SOURCE_PG" >/dev/null
: >"$WORK/curl.entrada"
run copias copiar
docker unpause "$SOURCE_PG" >/dev/null
expect_refused "a PostgreSQL that does not answer" "is not running or does not answer"
# A copy that fails after it started: the first database is already dumped when the second cannot be read.
write_config
docker exec "$SOURCE_PG" psql -U postgres -q -c 'ALTER DATABASE keycloak RENAME TO keycloak_aparte' >/dev/null
: >"$WORK/curl.entrada"
run copias copiar
docker exec "$SOURCE_PG" psql -U postgres -q -c 'ALTER DATABASE keycloak_aparte RENAME TO keycloak' >/dev/null
expect_refused "a copy that fails halfway" "the facts of keycloak could not be read"
same "the failure halfway is in the record" "$(grep -c ' operacion=copia .* resultado=fallo detalle=".*the facts of keycloak' "$WORK/estado/copias.log")" 1
[[ "$OUTPUT" == *"resultado=fallo"* ]] || fail "the failure is not in the record"
same "a failed copy leaves no directory" "$(sets | wc -l) $(find "$DESTINATION" -name '.en-curso-*' | wc -l)" "1 0"
check "and it is signalled as a failure" grep -q -x -F "url = \"https://hc.test/ping/$HC_BACKUP/fail\"" "$WORK/curl.entrada"
no_secret "a failed copy"
# Somebody else running the copies by hand is refused, and that is not a failed run of the copies.
BEFORE_LOG=$(sha256sum <"$WORK/estado/copias.log")
chown 12345 "$WORK/estado"
: >"$WORK/curl.entrada"
run copias copiar
chown "$(id -u)" "$WORK/estado"
expect_refused "a run by somebody who is not the user of the copies" "run this as the user of the copies"
same "it leaves no line in the record and sends no signal" "$(sha256sum <"$WORK/estado/copias.log") $(wc -c <"$WORK/curl.entrada")" "$BEFORE_LOG 0"
chmod 644 "$WORK/avisos.env"
: >"$WORK/curl.entrada"
run copias copiar
expect_ok "a copy is made without signals"
[[ "$OUTPUT" == *"must have mode 600"* ]] || fail "a signals file others can read is not reported"
same "a signals file others can read is not used" "$(wc -c <"$WORK/curl.entrada")" 0
chmod 600 "$WORK/avisos.env"

step "copiar waits for a deployment"
exec {HELD}>>"$WORK/candado"
flock "$HELD"
(sleep 4 && date +%s >"$WORK/liberado" && flock --unlock "$HELD") &
run copias copiar
wait
expect_ok "a copy is made after the deployment"
exec {HELD}>&-
SET=$(newest_set)
[[ "$(stat -c %Y "$DESTINATION/$SET/SHA256SUMS")" -ge "$(cat "$WORK/liberado")" ]] || fail "the copy did not wait for the lock"
pass "it waited for the lock of the deployment"

# ---------------------------------------------------------------------------------------------------------------
step "verificar"
: >"$WORK/curl.entrada"
run copias verificar
expect_ok "the copies are verified and a dump is restored"
[[ "$OUTPUT" == *"sums match in 1 copies"*"both databases restored and equal"* ]] || fail "the record does not say what was verified"
same "the disposable PostgreSQL is removed" "$(containers_of "$RESTORE" | wc -l)" 0
same "the environment is untouched" "$(source_psql -d dentasoft -c "SELECT count(*) FROM paciente_de_prueba")" "$FACTS_BEFORE"
check "it is signalled as a success" grep -q -x -F "url = \"https://hc.test/ping/$HC_RESTORE_TEST\"" "$WORK/curl.entrada"
no_secret "verificar"

step "verificar: what it catches"
cp -p "$DESTINATION/$SET/keycloak.dump.age" "$WORK/original"
printf 'x' | dd of="$DESTINATION/$SET/keycloak.dump.age" bs=1 seek=200 conv=notrunc status=none
: >"$WORK/curl.entrada"
run copias verificar
expect_refused "a copy that changed on disk" "does not match its sums"
check "and it is signalled as a failure" grep -q -x -F "url = \"https://hc.test/ping/$HC_RESTORE_TEST/fail\"" "$WORK/curl.entrada"
cp -p "$WORK/original" "$DESTINATION/$SET/keycloak.dump.age"
mv "$DESTINATION/$SET/caddy-data.tar.age" "$WORK/original"
run copias verificar
expect_refused "a copy with a file missing" "does not match its sums"
mv "$WORK/original" "$DESTINATION/$SET/caddy-data.tar.age"
write_config "DENTASOFT_BACKUP_MAX_AGE_HOURS=1"
mkdir "$WORK/aparte" && mv "$DESTINATION"/* "$WORK/aparte/"
cp -rp "$WORK/aparte/$SET" "$DESTINATION/2020-01-05T031500Z"
run copias verificar
expect_refused "copies that stopped being made" "hours old"
rm -rf "$DESTINATION/2020-01-05T031500Z"
run copias verificar
expect_refused "a destination without copies" "there is no copy"
mv "$WORK/aparte"/* "$DESTINATION/"
write_config
SET=$(sets | head -n 1)

# ---------------------------------------------------------------------------------------------------------------
step "restaurar: the drill, with the private key"
run restaurar --copia "$DESTINATION/$SET" --clave "$WORK/clave.txt" --claves-cifrado "$WORK/claves-cifrado.env" --conservar
expect_ok "the copy is decrypted, restored and equal to its manifest"
[[ "$OUTPUT" == *"Restore verified: copy $SET"* ]] || fail "the drill does not say which copy it verified"
[[ "$OUTPUT" == *"dentasoft.rls_forzado=2"*"dentasoft.flyway=2 migraciones, la ultima 002"*"keycloak.realm_dentasoft=1"* ]] ||
    fail "the drill does not show the facts of the restored databases"
[[ "$OUTPUT" == *"ok   patient.national_id decrypts with these keys"*"ok   patient.national_id_hash matches the blind index key"* ]] ||
    fail "the drill does not say that an encrypted field decrypts with the keys of the password manager"
no_secret "restaurar"
same "a value of each key version is checked" \
    "$(grep -c -F "ok   patient.national_id decrypts with these keys" <<<"$OUTPUT")" 2
for secret in "$(vector claro)" "$(vector cifrado)" "$(vector indice)" "$(vector claro_v2)" "$(vector cifrado_v2)" \
    "$(vector indice_v2)" "$(vector clave_campos_rotadas | cut -d, -f1)" "$(vector clave_campos)" "$(vector clave_indice)"; do
    [[ "$OUTPUT" != *"$secret"* ]] || { OUTPUT=""; fail "the drill shows a key, an encrypted value or a decrypted one"; }
done
pass "the drill shows no key of the fields, no encrypted value and no decrypted one"
RESTORED_PG=$(docker ps -q --filter "label=com.docker.compose.project=$RESTORE" --filter label=com.docker.compose.service=postgres)
restored_psql() { docker exec -i "$RESTORED_PG" psql -U postgres -X -q -At -v ON_ERROR_STOP=1 -d dentasoft "$@"; }
same "the rows are there" "$(restored_psql -c "SELECT count(*) FROM paciente_de_prueba WHERE nombre = '$ROW_MARKER'")" 1
same "and still closed to the owner of the table" \
    "$(restored_psql -c "SET ROLE dentasoft_owner; SELECT count(*) FROM paciente_de_prueba")" 0
same "the application role keeps its privileges" \
    "$(restored_psql -c "SELECT has_table_privilege('dentasoft_app', 'paciente_de_prueba', 'SELECT') AND has_database_privilege('dentasoft_app', 'dentasoft', 'CONNECT') AND NOT has_database_privilege('keycloak', 'dentasoft', 'CONNECT')")" t
same "the disposable PostgreSQL publishes no port" "$(docker port "$RESTORED_PG" | wc -l)" 0
same "and keeps its data in memory" "$(docker inspect --format '{{range .Mounts}}{{.Type}} {{end}}' "$RESTORED_PG")" ""
run restaurar --retirar
expect_ok "the disposable PostgreSQL is removed on request"
same "nothing of it is left" "$(containers_of "$RESTORE" | wc -l)" 0

step "restaurar: what it refuses"
FIELD_KEYS_FILE=$WORK/claves-cifrado.env
run restaurar --copia "$DESTINATION/$SET" --clave "$WORK/otra-clave.txt" --claves-cifrado "$FIELD_KEYS_FILE"
expect_refused "another key" "does not open the copy"
same "and it starts nothing" "$(containers_of "$RESTORE" | wc -l)" 0
run restaurar --copia "$DESTINATION/$SET" --clave "$WORK/copias.env" --claves-cifrado "$FIELD_KEYS_FILE"
expect_refused "a file that is not a key" "not an age identity"
cp -rp "$DESTINATION/$SET" "$WORK/alterada"
printf 'x' | dd of="$WORK/alterada/dentasoft.dump.age" bs=1 seek=300 conv=notrunc status=none
run restaurar --copia "$WORK/alterada" --clave "$WORK/clave.txt" --claves-cifrado "$FIELD_KEYS_FILE"
expect_refused "a copy that changed" "do not match SHA256SUMS"
run env DENTASOFT_RESTORE_PROJECT="$SOURCE" bash "$INFRA/staging/restaurar.sh" --copia "$DESTINATION/$SET" \
    --clave "$WORK/clave.txt" --claves-cifrado "$FIELD_KEYS_FILE"
expect_refused "restoring into the project that was copied" "refusing to restore"

step "restaurar: the keys of the encrypted fields"
run restaurar --copia "$DESTINATION/$SET" --clave "$WORK/clave.txt"
same "a drill without the keys of the fields is bad usage" "$CODE" 2
[[ "$OUTPUT" == *"needs --claves-cifrado"*"only in the password manager"* ]] || fail "the drill does not say where the keys are"
pass "and it says they are only in the password manager"
same "and it starts nothing" "$(containers_of "$RESTORE" | wc -l)" 0
write_field_keys "$WORK/otras-claves.env" "1:$(printf '%.0s02' {1..32})" "$(vector clave_indice)"
run restaurar --copia "$DESTINATION/$SET" --clave "$WORK/clave.txt" --claves-cifrado "$WORK/otras-claves.env"
expect_refused "keys of the fields that are not the ones of the copy" "do not match these keys"
same "and the disposable PostgreSQL is removed" "$(containers_of "$RESTORE" | wc -l)" 0
write_field_keys "$WORK/sin-rotar.env" "$(vector clave_campos)" "$(vector clave_indice)"
run restaurar --copia "$DESTINATION/$SET" --clave "$WORK/clave.txt" --claves-cifrado "$WORK/sin-rotar.env"
expect_refused "keys without the version of the newer rows" "do not match these keys"
write_field_keys "$WORK/otro-indice.env" "$(vector clave_campos_rotadas)" "$(printf '%.0s0b' {1..32})"
run restaurar --copia "$DESTINATION/$SET" --clave "$WORK/clave.txt" --claves-cifrado "$WORK/otro-indice.env"
expect_refused "a blind index key that is not the one of the copy" "do not match these keys"
[[ "$OUTPUT" == *"FAIL patient.national_id_hash does not match the blind index key"* ]] || fail "it does not say which key is wrong"
pass "and it says it is the blind index key"
grep -v '^DENTASOFT_CRYPTO_BLIND_INDEX_KEY=' "$FIELD_KEYS_FILE" >"$WORK/sin-indice.env"
run restaurar --copia "$DESTINATION/$SET" --clave "$WORK/clave.txt" --claves-cifrado "$WORK/sin-indice.env"
expect_refused "a file without the blind index key" "needs the lines DENTASOFT_CRYPTO_FIELD_KEYS"
write_field_keys "$WORK/mal-formadas.env" "1:clave-que-no-se-muestra" "$(vector clave_indice)"
run restaurar --copia "$DESTINATION/$SET" --clave "$WORK/clave.txt" --claves-cifrado "$WORK/mal-formadas.env"
expect_refused "keys that are not hexadecimal" "DENTASOFT_CRYPTO_FIELD_KEYS is not a list"
[[ "$OUTPUT" != *clave-que-no-se-muestra* ]] || fail "a malformed key is shown"
pass "a malformed key is not shown"
same "a refused key starts nothing" "$(containers_of "$RESTORE" | wc -l)" 0
run restaurar --copia "$DESTINATION/$SET" --clave "$WORK/clave.txt" --claves-cifrado "$WORK/no-existe.env"
expect_refused "a key file that does not exist" "cannot be read"
run restaurar --copia "$DESTINATION/$SET" --clave "$WORK/clave.txt" --extraer manifiesto.txt.age --claves-cifrado "$FIELD_KEYS_FILE"
same "--claves-cifrado with --extraer is bad usage" "$CODE" 2
run env DENTASOFT_RESTORE_PROJECT=dentasoft-staging bash "$INFRA/staging/restaurar.sh" --retirar
expect_refused "removing the test environment" "refusing to restore"
same "the environment is still running, with its rows" "$(source_psql -d dentasoft -c "SELECT count(*) FROM paciente_de_prueba")" "$FACTS_BEFORE"

# ---------------------------------------------------------------------------------------------------------------
step "restaurar: the key pair and one decrypted file, for a real recovery"
run restaurar --generar-clave "$WORK/nueva-clave.txt"
expect_ok "a key pair is made"
same "the public key is shown, and it is the one of the file" "$(tail -n 1 <<<"$OUTPUT")" \
    "$(sed -n 's/^# public key: //p' "$WORK/nueva-clave.txt")"
[[ "$OUTPUT" != *AGE-SECRET-KEY-* ]] || { OUTPUT=""; fail "the private key is shown"; }
pass "the private key is not shown"
same "the key file is for its owner only" "$(stat -c '%a' "$WORK/nueva-clave.txt")" 600
run restaurar --generar-clave "$WORK/nueva-clave.txt"
expect_refused "a key over an existing file" "a key is never overwritten"
same "one file of the copy, decrypted into a pipe" \
    "$(restaurar --copia "$DESTINATION/$SET" --clave "$WORK/clave.txt" --extraer manifiesto.txt.age 2>/dev/null | sed -n 's/^copia=//p')" "$SET"
same "a decrypted dump is a PostgreSQL archive" \
    "$(restaurar --copia "$DESTINATION/$SET" --clave "$WORK/clave.txt" --extraer dentasoft.dump.age 2>/dev/null | head -c 5)" PGDMP
run restaurar --copia "$DESTINATION/$SET" --clave "$WORK/clave.txt" --extraer ../clave.txt
expect_refused "a path instead of a file of the copy" "takes the name of one file of the copy"
run restaurar --copia "$DESTINATION/$SET" --clave "$WORK/otra-clave.txt" --extraer dentasoft.dump.age
expect_refused "extracting with the wrong key" "this key does not open the copy"

run restaurar --copia "$DESTINATION/$SET" --clave "$WORK/clave.txt" --extraer manifiesto.txt.age --conservar
same "an option that --extraer would ignore is bad usage" "$CODE" 2
run restaurar --retirar --copia "$DESTINATION/$SET" --clave "$WORK/clave.txt"
same "an option that --retirar would ignore is bad usage" "$CODE" 2
run restaurar --generar-clave "$WORK/tercera-clave.txt" --copia "$DESTINATION/$SET"
same "an option that --generar-clave would ignore is bad usage" "$CODE" 2
[[ ! -e "$WORK/tercera-clave.txt" ]] || fail "a refused --generar-clave made a key"
pass "a refused --generar-clave makes no key"
cp -r "$DESTINATION/$SET" "$WORK/con-extra"
cp "$WORK/con-extra/manifiesto.txt.age" "$WORK/con-extra/extra.txt.age"
run restaurar --copia "$WORK/con-extra" --clave "$WORK/clave.txt" --extraer extra.txt.age
expect_refused "a file the sums do not cover" "is not among the files of SHA256SUMS"

step "Clear text never rests in Docker's logs"
# A container that decrypts, kept alive long enough to look at how Docker runs it.
# shellcheck disable=SC2016  # expanded by the bash that is started, not by this one
env HERE="$HERE_STAGING" INFRA="$INFRA" bash -c '
    source "$HERE/copias-comun.sh"
    ensure_tools_image >&2
    decrypt_with "$1" bash -c "age --decrypt --identity /run/clave/identidad >/dev/null; sleep 20" <"$2"
' probe "$WORK/clave.txt" "$DESTINATION/$SET/manifiesto.txt.age" &
PROBE=""
for _ in $(seq 1 40); do
    PROBE=$(docker ps --quiet --filter "ancestor=$TOOLS_IMAGE" | head -n 1)
    [[ -z "$PROBE" ]] || break
    sleep 0.5
done
[[ -n "$PROBE" ]] || fail "the container that decrypts did not start"
same "a tools container has no log driver" "$(docker inspect --format '{{.HostConfig.LogConfig.Type}}' "$PROBE")" none
docker kill "$PROBE" >/dev/null 2>&1 || true
wait || true

step "Retention: 7 daily and 4 weekly"
rm -rf "${DESTINATION:?}"/*
# One copy a day for the last 60 days, and a second one on some of them.
for days in $(seq 1 60); do
    mkdir "$DESTINATION/$(date -u -d "$days days ago" +%Y-%m-%d)T031500Z"
    [[ $((days % 9)) -ne 0 ]] || mkdir "$DESTINATION/$(date -u -d "$days days ago" +%Y-%m-%d)T010000Z"
done
run copias copiar
expect_ok "a copy is made and the old ones are pruned"
KEPT=$(sets)
for days in 0 1 2 3 4 5 6; do
    grep -q "^$(date -u -d "$days days ago" +%Y-%m-%d)T" <<<"$KEPT" || fail "the copy of $days days ago was pruned"
done
pass "the last 7 days are kept"
same "one copy per day" "$(cut -c1-10 <<<"$KEPT" | sort | uniq -d | wc -l)" 0
WEEKS=$(while read -r name; do date -u -d "${name:0:10}" +%G-%V; done <<<"$KEPT" | sort -u)
for back in 0 1 2 3; do
    grep -q -x "$(date -u -d "$((back * 7)) days ago" +%G-%V)" <<<"$WEEKS" || fail "no copy is kept of the week $back weeks ago"
done
pass "the last 4 weeks have a copy"
OLDEST=$(head -n 1 <<<"$KEPT")
[[ "$(date -u -d "${OLDEST:0:10}" +%s)" -ge "$(date -u -d '28 days ago 00:00' +%s)" ]] || fail "a copy older than 4 weeks is kept: $OLDEST"
COUNT=$(wc -l <<<"$KEPT")
[[ "$COUNT" -ge 7 && "$COUNT" -le 10 ]] || fail "$COUNT copies are kept, expected between 7 and 10"
pass "nothing older than 4 weeks is kept ($COUNT copies)"
# The newest of each earlier week is its last day: the Sunday, when there is a copy every day.
for name in $(head -n $((COUNT - 7)) <<<"$KEPT"); do
    same "the weekly copy $name is a Sunday's" "$(date -u -d "${name:0:10}" +%u)" 7
done

# ---------------------------------------------------------------------------------------------------------------
step "Uptime Kuma: what its Compose file may do"
CONFIG_JSON=$(cd "$INFRA" && docker compose --env-file staging/imagenes.env --file compose.monitor.yml config --format json)
# has <what> <jq expression that must be true>
has() {
    jq -e "$2" <<<"$CONFIG_JSON" >/dev/null || fail "$1"
    pass "$1"
}
has "one service and its own project" '.name == "dentasoft-monitor" and (.services | keys == ["uptime-kuma"])'
has "its image is pinned by digest" '.services["uptime-kuma"].image | test(":[^:@]+@sha256:[0-9a-f]{64}$")'
has "its only port is on 127.0.0.1" \
    '.services["uptime-kuma"].ports | length == 1 and .[0].host_ip == "127.0.0.1" and .[0].target == 3001'
has "it has a memory limit" '(.services["uptime-kuma"].deploy.resources.limits.memory | tonumber) > 0'
has "it restarts with the server" '.services["uptime-kuma"].restart == "unless-stopped"'
has "nothing is writable but its data, and it has no capability" \
    '.services["uptime-kuma"] | .read_only == true and .cap_drop == ["ALL"] and (.security_opt | index("no-new-privileges:true") != null)'
has "it mounts nothing of the server: two volumes of its own" \
    '[.services["uptime-kuma"].volumes[] | select(.type != "volume")] == [] and (.volumes | keys == ["ca", "uptime-kuma-data"]) and ([.volumes[] | select(.external == true)] == [])'
has "it is in no network of the environment" \
    '(.services["uptime-kuma"].networks | keys == ["monitor"]) and ([.networks[] | select(.external == true)] == [])'
same "imagenes.env pins the slim, rootless variant" "$(grep -c 'UPTIME_KUMA_IMAGE=louislam/uptime-kuma:[0-9.]*-slim-rootless@sha256:' "$INFRA/staging/imagenes.env")" 1

step "Uptime Kuma: started by monitor.sh"
run monitor arrancar
expect_ok "Uptime Kuma starts"
[[ "$OUTPUT" == *"is not running: nothing to check"* ]] || fail "it does not say that there is no proxy to check"
KUMA=$(docker ps -q --filter "label=com.docker.compose.project=$MONITOR" --filter label=com.docker.compose.service=uptime-kuma)
same "it is healthy" "$(docker inspect --format '{{.State.Health.Status}}' "$KUMA")" healthy
same "it is published on the loopback address only" "$(docker port "$KUMA")" "3001/tcp -> 127.0.0.1:$MONITOR_PORT"
same "it runs as an unprivileged user" "$(docker exec "$KUMA" id -u)" 1000
same "it has Caddy's root certificate" "$(docker exec "$KUMA" cat /ca/root.crt)" "certificado raiz de prueba"
same "and nothing else of Caddy's volume" "$(docker exec "$KUMA" sh -c 'ls -A /ca | wc -l')" 1
same "Node trusts that certificate file" "$(docker exec "$KUMA" printenv NODE_EXTRA_CA_CERTS)" /ca/root.crt
run monitor arrancar
expect_ok "starting it again changes nothing"
same "the same container" "$(docker ps -q --filter "label=com.docker.compose.project=$MONITOR")" "$KUMA"
# A stand-in for the proxy of the environment: first without its URLs, then with one nobody answers at.
fake_proxy() {
    docker rm -f "$SOURCE-proxy" >/dev/null 2>&1 || true
    docker run -d --name "$SOURCE-proxy" --label "com.docker.compose.project=$SOURCE" \
        --label com.docker.compose.service=proxy "$@" "$TOOLS_IMAGE" sleep 600 >/dev/null
}
fake_proxy
run monitor arrancar
expect_refused "a proxy that does not say its URLs" "does not say its https URLs"
fake_proxy --env DENTASOFT_URLS_API=https://api.dentasoft.test
run monitor arrancar
expect_refused "an environment Uptime Kuma cannot reach" "Uptime Kuma does not reach the environment"
[[ "$OUTPUT" == *"FAILED  https://api.dentasoft.test/actuator/health/readiness"* ]] ||
    fail "the URL that failed is not named, with the path that is watched"
pass "the URL that failed is named, with the path that is watched"
docker rm -f "$SOURCE-proxy" >/dev/null

step "latido: the heartbeat"
: >"$WORK/curl.entrada"
: >"$WORK/curl.argumentos"
run latido
expect_ok "the heartbeat runs"
same "healthy: it says so" "$(cat "$WORK/curl.entrada")" "url = \"https://hc.test/ping/$HC_HEARTBEAT\""
docker pause "$KUMA" >/dev/null
: >"$WORK/curl.entrada"
run latido
docker unpause "$KUMA" >/dev/null
expect_ok "the heartbeat runs with Uptime Kuma paused"
same "paused: it says fail" "$(cat "$WORK/curl.entrada")" "url = \"https://hc.test/ping/$HC_HEARTBEAT/fail\""
no_secret "latido"
run monitor parar
expect_ok "Uptime Kuma stops"
: >"$WORK/curl.entrada"
run latido
expect_ok "the heartbeat runs without Uptime Kuma"
same "missing: it says fail" "$(cat "$WORK/curl.entrada")" "url = \"https://hc.test/ping/$HC_HEARTBEAT/fail\""
same "its data is kept" "$(docker volume ls -q --filter "name=${MONITOR}_uptime-kuma-data")" "${MONITOR}_uptime-kuma-data"
check "no signal URL is an argument of curl" bash -c "! grep -q -F -e hc.test -e '$HC_HEARTBEAT' $WORK/curl.argumentos"
chmod 644 "$WORK/avisos.env"
: >"$WORK/curl.entrada"
run latido
expect_ok "the heartbeat runs with a signals file others can read"
same "and sends nothing" "$(wc -c <"$WORK/curl.entrada")" 0

echo
echo "All $PASSED checks passed."
