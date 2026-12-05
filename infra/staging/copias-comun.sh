# shellcheck shell=bash
# shellcheck disable=SC2034  # constants and results for the scripts that source this file
# Shared by copias.sh, restaurar.sh and latido.sh (M03-T06, ADR 0025). Sourced, never run.
# Documentation: docs/operaciones/copias-y-monitorizacion.md.
#
# The caller sets HERE (this directory) and INFRA (its parent) before sourcing, with `set -euo pipefail`.
#
# Rules every function here keeps:
#   - clear text only travels through pipes, between containers: it is never written to a disk;
#   - Docker gets streams and named volumes, never a path of this machine, so the same code runs on the server,
#     in Git Bash on Windows and in a container that only has the Docker socket;
#   - a database is only ever written in the disposable project (`require_disposable`), never in the environment;
#   - the URLs of the signals (healthchecks.io) are secrets: they never reach a log, an error message or the
#     argument list of a process.

# The Compose project that is copied. DENTASOFT_BACKUP_PROJECT is a test hook: every run that uses it says so.
readonly DEFAULT_PROJECT=dentasoft-staging
PROJECT=${DENTASOFT_BACKUP_PROJECT:-$DEFAULT_PROJECT}
readonly PROJECT
# Where a copy is restored. Only names with this prefix are ever started, written or removed.
readonly RESTORE_PREFIX=dentasoft-restauracion
RESTORE_PROJECT=${DENTASOFT_RESTORE_PROJECT:-$RESTORE_PREFIX}
readonly RESTORE_PROJECT
readonly DISPOSABLE_LABEL=es.crisbr.dentasoft.desechable
# Uptime Kuma (compose.monitor.yml). DENTASOFT_MONITOR_PROJECT is a test hook.
MONITOR_PROJECT=${DENTASOFT_MONITOR_PROJECT:-dentasoft-monitor}
readonly MONITOR_PROJECT
readonly MONITOR_SERVICE=uptime-kuma
readonly DATABASES=(dentasoft keycloak)
readonly CADDY_VOLUME=${PROJECT}_caddy-data
# Caddy's certificate authority inside its volume: the public certificate and its private key.
readonly CA_CERTIFICATE=caddy/pki/authorities/local/root.crt
readonly CA_KEY=caddy/pki/authorities/local/root.key
# A copy: the UTC second it started. Nothing else in the destination is ever listed or removed.
readonly SET_PATTERN='^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{6}Z$'
readonly AGE_HEADER='age-encryption.org/v1'
readonly RECIPIENT_PATTERN='^age1[0-9a-z]{58}$'
readonly SIGNAL_URL_PATTERN='^https://[A-Za-z0-9.-]+(:[0-9]+)?/[A-Za-z0-9/_-]+$'
# What every tools container runs with: no network, nothing writable, no capability, and no log. Docker's
# default log driver keeps what a container writes to its standard output in a file of the host until the
# container is removed: for a container that decrypts, or that makes a key, that is clear text on a disk.
readonly SANDBOX=(--rm --interactive --network none --read-only --cap-drop ALL --log-driver none
    --security-opt no-new-privileges:true --memory 256m --pids-limit 64)

TOOLS_IMAGE=""

die() {
    echo "ERROR: $*" >&2
    exit 1
}

note() {
    echo "  $*"
}

now() {
    date -u +%Y-%m-%dT%H:%M:%SZ
}

# One line for a log: no control characters, no double quotes, at most 300 characters.
one_line() {
    tr -d '\000-\010\013-\037\177' | tr '\n"' " '" | cut -c1-300
}

# setting <file> <KEY>: the value of the last KEY=value line of the file, or nothing. The file is never sourced.
setting() {
    [[ -r "$1" ]] || return 0
    sed -n "s/^$2=//p" "$1" | tail -n 1
}

# The PostgreSQL image of the environment (staging/imagenes.env), pinned by digest.
postgres_image() {
    local image
    image=$(setting "$HERE/imagenes.env" POSTGRES_IMAGE)
    [[ "$image" =~ @sha256:[0-9a-f]{64}$ ]] || die "POSTGRES_IMAGE in staging/imagenes.env is not pinned by digest."
    printf '%s' "$image"
}

# Builds the tools image (staging/copias/Dockerfile) unless this machine already has it. Its tag is the hash of
# what it is built from, so a change of the Dockerfile or of the PostgreSQL image builds a new one.
ensure_tools_image() {
    local base hash
    base=$(postgres_image)
    hash=$({ cat "$HERE/copias/Dockerfile"; printf '%s' "$base"; } | sha256sum | cut -c1-16)
    TOOLS_IMAGE=dentasoft-copias:$hash
    docker image inspect "$TOOLS_IMAGE" >/dev/null 2>&1 && return 0
    note "building the tools image $TOOLS_IMAGE (once per version)"
    # A relative context: Docker on Windows does not understand a Git Bash path.
    (cd "$HERE" && docker build --quiet --build-arg "POSTGRES_IMAGE=$base" --tag "$TOOLS_IMAGE" copias) >/dev/null ||
        die "the tools image could not be built (it downloads age from GitHub: is there a network?)."
}

# container_of <project> <service>: the running container of a Compose service, or nothing.
container_of() {
    docker ps --quiet \
        --filter "label=com.docker.compose.project=$1" \
        --filter "label=com.docker.compose.service=$2" | head -n 1
}

# Clear text on stdin, an age file on stdout. Only the public key is needed.
encrypt() {
    docker run "${SANDBOX[@]}" --user 65534:65534 "$TOOLS_IMAGE" age --encrypt --recipient "$1"
}

# decrypt_with <identity file> <command...>: runs the command in a tools container, with the age file on stdin
# and the identity at /run/clave/identidad. The identity travels on stdin, ahead of the age file, and only exists
# in the memory of that container: no path of this machine is mounted.
decrypt_with() {
    local identity=$1 size
    shift
    size=$(wc -c <"$identity" | tr -d ' ')
    # shellcheck disable=SC2016  # expanded by the bash of the container, not by this one
    { printf '%s\n' "$size"; cat "$identity"; cat; } |
        docker run "${SANDBOX[@]}" --user 65534:65534 --tmpfs /run/clave:size=1m,mode=700,uid=65534,gid=65534 \
            "$TOOLS_IMAGE" bash -o pipefail -c '
                umask 077
                IFS= read -r size
                head --bytes "$size" >/run/clave/identidad
                "$@"' decrypt "$@"
}

# facts <container> <database>: what a restored database must have in common with the one it was copied from,
# as `database.key=value` lines. Structure and the rows that do not change while the environment is in use;
# never a value of a row.
facts() {
    local container=$1 db=$2
    docker exec --interactive "$container" psql --username postgres --no-password --dbname "$db" \
        --no-psqlrc --quiet --tuples-only --no-align --set ON_ERROR_STOP=1 --set "db=$db" --file - <<'SQL'
SELECT :'db' || '.propietario=' || pg_get_userbyid(datdba) FROM pg_database WHERE datname = current_database();
SELECT :'db' || '.permisos=' || coalesce((SELECT string_agg(a::text, ',' ORDER BY a::text) FROM unnest(datacl) AS a), '')
  FROM pg_database WHERE datname = current_database();
SELECT :'db' || '.extensiones=' || coalesce(string_agg(extname || ' ' || extversion, ',' ORDER BY extname), '')
  FROM pg_extension;
WITH tables AS (
  SELECT c.oid, c.relforcerowsecurity
  FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
  WHERE c.relkind IN ('r', 'p') AND n.nspname NOT IN ('pg_catalog', 'information_schema') AND n.nspname !~ '^pg_toast'
)
SELECT :'db' || '.tablas=' || (SELECT count(*) FROM tables) UNION ALL
SELECT :'db' || '.rls_forzado=' || (SELECT count(*) FROM tables WHERE relforcerowsecurity) UNION ALL
SELECT :'db' || '.politicas=' || (SELECT count(*) FROM pg_policy) UNION ALL
SELECT :'db' || '.indices=' || (SELECT count(*) FROM pg_index i JOIN tables t ON t.oid = i.indrelid);
SELECT to_regclass('public.flyway_schema_history') IS NOT NULL AS has_flyway \gset
\if :has_flyway
SELECT :'db' || '.flyway=' || count(*) || ' migraciones, la ultima ' ||
  coalesce((SELECT version FROM public.flyway_schema_history ORDER BY installed_rank DESC LIMIT 1), '-')
  FROM public.flyway_schema_history;
\endif
SELECT to_regclass('public.realm') IS NOT NULL AS has_realm \gset
\if :has_realm
SELECT :'db' || '.realm_dentasoft=' || count(*) FROM public.realm WHERE name = 'dentasoft';
\endif
SQL
}

# Stops unless the restore project is a disposable one. Called before anything is started, written or removed.
require_disposable() {
    [[ "$RESTORE_PROJECT" =~ ^$RESTORE_PREFIX(-[a-z0-9]+)*$ ]] ||
        die "refusing to restore into project '$RESTORE_PROJECT': only $RESTORE_PREFIX* is disposable."
    [[ "$RESTORE_PROJECT" != "$PROJECT" && "$RESTORE_PROJECT" != "$DEFAULT_PROJECT" ]] ||
        die "refusing to restore into the environment itself."
}

restore_compose() {
    require_disposable
    (cd "$INFRA" && docker compose --project-name "$RESTORE_PROJECT" --file compose.restauracion.yml "$@")
}

# The PostgreSQL of the disposable project, checked: its label says it is disposable and it publishes no port.
disposable_container() {
    local container
    require_disposable
    container=$(container_of "$RESTORE_PROJECT" postgres)
    [[ -n "$container" ]] || die "the disposable PostgreSQL is not running."
    [[ "$(docker inspect --format "{{index .Config.Labels \"$DISPOSABLE_LABEL\"}}" "$container")" == true ]] ||
        die "refusing to write to a container that is not marked as disposable."
    [[ -z "$(docker port "$container")" ]] || die "refusing to write to a container that publishes a port."
    printf '%s' "$container"
}

# Starts the disposable PostgreSQL, empty, with the roles and databases of postgres/init/. The caller removes
# it with disposable_down (usually from its EXIT trap).
disposable_up() {
    local secret container script
    command -v openssl >/dev/null || die "openssl is required."
    require_disposable
    secret=$(openssl rand -hex 24)
    [[ ${#secret} -eq 48 ]] || die "openssl did not generate a password."
    disposable_down
    POSTGRES_IMAGE=$(postgres_image) RESTORE_PASSWORD=$secret \
        restore_compose up --detach --wait --quiet-pull >/dev/null 2>&1 ||
        die "the disposable PostgreSQL did not start."
    container=$(disposable_container)
    for script in "$INFRA"/postgres/init/*.sh; do
        docker exec --interactive "$container" bash -s <"$script" >/dev/null 2>&1 ||
            die "postgres/init/$(basename "$script") failed in the disposable PostgreSQL."
    done
}

disposable_down() {
    # Here, and not only inside the command below: its refusal must be seen, and must stop the run.
    require_disposable
    POSTGRES_IMAGE=unused RESTORE_PASSWORD=unused \
        restore_compose down --volumes --remove-orphans >/dev/null 2>&1 || true
}

# restore_database <database>: a pg_dump archive on stdin replaces that database of the disposable PostgreSQL,
# with its owner, privileges and settings (pg_restore --create). Stops at the first error.
restore_database() {
    local db=$1 container
    container=$(disposable_container)
    docker exec "$container" dropdb --username postgres --no-password --if-exists --force "$db" || return 1
    docker exec --interactive "$container" pg_restore --username postgres --no-password \
        --create --exit-on-error --dbname postgres
}

# Reads the three signal URLs from the signals file into HC_HEARTBEAT, HC_BACKUP and HC_RESTORE_TEST. A file
# that others can read, or a value that is not an https URL, is ignored with a note that never shows the value.
load_signals() {
    local file=$1 mode name value
    HC_HEARTBEAT="" HC_BACKUP="" HC_RESTORE_TEST=""
    [[ -e "$file" ]] || { note "no signals file: nothing is sent to healthchecks.io"; return 0; }
    mode=$(stat -c %a "$file")
    [[ "$mode" == 600 || "$mode" == 400 ]] || { note "the signals file must have mode 600: ignored"; return 0; }
    [[ -r "$file" ]] || { note "the signals file cannot be read: ignored"; return 0; }
    for name in HEARTBEAT BACKUP RESTORE_TEST; do
        value=$(setting "$file" "DENTASOFT_HC_${name}_URL")
        [[ -n "$value" ]] || continue
        [[ "$value" =~ $SIGNAL_URL_PATTERN ]] || { note "DENTASOFT_HC_${name}_URL is not an https URL: ignored"; continue; }
        printf -v "HC_$name" '%s' "$value"
    done
}

# signal <url> [/start|/fail]: tells healthchecks.io. The URL reaches curl on its standard input, so it is not
# in the argument list of any process, and nothing curl says is shown. A signal that fails never fails the run.
# Three tries of 10 seconds at most: less than the 50 seconds dentasoft-heartbeat.service gives one run.
signal() {
    local url=$1 suffix=${2:-}
    [[ -n "$url" ]] || return 0
    printf 'url = "%s%s"\n' "$url" "$suffix" |
        curl --config - --silent --fail --max-time 10 --retry 2 --output /dev/null 2>/dev/null ||
        note "a signal to healthchecks.io could not be sent"
}
