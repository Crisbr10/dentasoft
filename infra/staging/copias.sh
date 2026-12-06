#!/usr/bin/env bash
# Encrypted backups of the test environment on the home server (M03-T06, ADR 0025).
# Documentation: docs/operaciones/copias-y-monitorizacion.md.
#
#   copiar      One copy: both databases (dentasoft, keycloak) and Caddy's volume (its certificate authority),
#               encrypted with age, then the old copies are pruned. A systemd timer runs it every night.
#   verificar   Checks every stored copy against its sums, and proves a dump can be restored: it dumps both
#               databases again and restores them into a disposable PostgreSQL. A systemd timer runs it every week.
#   estado      Lists the copies and the last lines of the record. Changes nothing.
#
# What it guarantees:
#   - `pg_dump` runs inside the environment's PostgreSQL container, over its local socket: no password and no
#     extra role. Its output goes through a pipe to `age`, in another container without network. Clear text is
#     never written to a disk; only age files reach the destination.
#   - Only the PUBLIC key is on this machine. Nothing here can read a copy: decrypting is restaurar.sh, with the
#     private key, on another machine. So `verificar` covers everything except the decryption.
#   - A copy appears in the destination only when it is complete (it is written aside and renamed), and old copies
#     are removed only after a new one succeeded.
#   - The destination must be on its own mount: if the disk is not mounted, nothing is written to the system disk.
#   - It waits for a deployment to finish and holds the deployment lock, so the environment does not change while
#     it is copied.
#   - It never restores into the environment, never prints a secret and never shows a signal URL.
#
# Settings: /etc/dentasoft-copias/copias.env (no secret) and /etc/dentasoft-copias/avisos.env (the signal URLs
# of healthchecks.io: mode 600). instalar-copias.sh writes both. Test hooks, announced when used:
# DENTASOFT_BACKUP_CONFIG, DENTASOFT_BACKUP_SIGNALS, DENTASOFT_BACKUP_PROJECT and DENTASOFT_RESTORE_PROJECT.
#
# Usage, on the server:
#   bash infra/staging/copias.sh copiar | verificar | estado
set -euo pipefail
# The output of docker, stat, df and date is parsed: it must not be translated.
export LC_ALL=C LANG=C
# Copies are for their owner and its group (the administrator, who takes them to another machine to restore
# them): they are age files. Nobody else.
umask 027

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
INFRA=$(dirname "$HERE")
readonly INFRA
# shellcheck source=infra/staging/copias-comun.sh
source "$HERE/copias-comun.sh"

readonly CONFIG=${DENTASOFT_BACKUP_CONFIG:-/etc/dentasoft-copias/copias.env}
readonly SIGNALS=${DENTASOFT_BACKUP_SIGNALS:-/etc/dentasoft-copias/avisos.env}
readonly REQUIRED_TOOLS=(docker flock mountpoint sha256sum curl openssl find df realpath)

DESTINATION="" MOUNT="" RECIPIENT="" STATE="" LOCK_FILE=""
KEEP_DAILY=7 KEEP_WEEKLY=4 MIN_FREE_MB=1024 MAX_AGE_HOURS=26
OPERATION="" SET_ID="" WORK="" SIGNAL_URL="" DISPOSABLE=0 PRUNED=0 FAILURE=""

usage() {
    cat <<'EOF'
Usage: bash infra/staging/copias.sh copiar | verificar | estado

  copiar      copy both databases and Caddy's volume, encrypted, and prune old copies
  verificar   check the stored copies and restore a fresh dump into a disposable PostgreSQL
  estado      list the copies and the last lines of the record
EOF
}

# number <KEY> <default>: a positive integer setting.
number() {
    local value
    value=$(setting "$CONFIG" "$1")
    [[ -n "$value" ]] || { printf '%s' "$2"; return 0; }
    [[ "$value" =~ ^[1-9][0-9]{0,5}$ ]] || die "$1 in $CONFIG must be a positive number."
    printf '%s' "$value"
}

load_settings() {
    local tool missing=()
    for tool in "${REQUIRED_TOOLS[@]}"; do
        command -v "$tool" >/dev/null || missing+=("$tool")
    done
    [[ ${#missing[@]} -eq 0 ]] || die "missing tools: ${missing[*]}"
    [[ -r "$CONFIG" ]] || die "$CONFIG cannot be read: run instalar-copias.sh first."
    [[ "$CONFIG" == /etc/dentasoft-copias/copias.env && "$PROJECT" == "$DEFAULT_PROJECT" &&
        "$RESTORE_PROJECT" == "$RESTORE_PREFIX" ]] || note "test hooks in use: config $CONFIG, project $PROJECT"

    DESTINATION=$(setting "$CONFIG" DENTASOFT_BACKUP_DESTINATION)
    MOUNT=$(setting "$CONFIG" DENTASOFT_BACKUP_MOUNT)
    RECIPIENT=$(setting "$CONFIG" DENTASOFT_BACKUP_RECIPIENT)
    STATE=$(setting "$CONFIG" DENTASOFT_BACKUP_STATE)
    LOCK_FILE=$(setting "$CONFIG" DENTASOFT_BACKUP_LOCK)
    [[ -n "$LOCK_FILE" ]] || LOCK_FILE=$INFRA/.env.staging.lock
    KEEP_DAILY=$(number DENTASOFT_BACKUP_KEEP_DAILY 7)
    KEEP_WEEKLY=$(number DENTASOFT_BACKUP_KEEP_WEEKLY 4)
    MIN_FREE_MB=$(number DENTASOFT_BACKUP_MIN_FREE_MB 1024)
    MAX_AGE_HOURS=$(number DENTASOFT_BACKUP_MAX_AGE_HOURS 26)
    WAIT_SECONDS=$(number DENTASOFT_BACKUP_WAIT_SECONDS 300)

    [[ "$DESTINATION" == /* && "$DESTINATION" != *[[:space:]]* ]] || die "DENTASOFT_BACKUP_DESTINATION must be an absolute path."
    [[ "$MOUNT" == /* ]] || die "DENTASOFT_BACKUP_MOUNT must be an absolute path."
    [[ "$DESTINATION" == "${MOUNT%/}"/* ]] || die "the destination must be inside DENTASOFT_BACKUP_MOUNT ($MOUNT)."
    # Without this, a disk that is not mounted would send the copies to the system disk, silently.
    mountpoint -q "$MOUNT" || die "$MOUNT is not mounted: no copy is written anywhere else."
    [[ -d "$DESTINATION" && ! -L "$DESTINATION" ]] || die "$DESTINATION is not a directory."
    # A link on the way could lead out of the mount that was just checked.
    [[ "$(realpath -- "$DESTINATION")" == "${DESTINATION%/}" ]] || die "$DESTINATION goes through a symbolic link."
    [[ "$(stat -c %a "$DESTINATION")" =~ 0$ ]] || die "$DESTINATION must not be open to other users (mode 750 or 700)."
    [[ "$RECIPIENT" =~ $RECIPIENT_PATTERN ]] || die "DENTASOFT_BACKUP_RECIPIENT must be an age public key (age1...)."
    [[ -d "$STATE" ]] || die "DENTASOFT_BACKUP_STATE ($STATE) is not a directory."
}

# What `copiar` and `verificar` need on top of the settings: they write, and they talk to Docker.
require_operator() {
    [[ -w "$STATE" ]] || die "$STATE is not writable: run this as the user of the copies (systemctl start ...)."
    [[ "$OPERATION" != copia || -w "$DESTINATION" ]] || die "$DESTINATION is not writable by this user."
    docker info >/dev/null 2>&1 || die "Docker is not reachable."
}

# record <result> <detail>: one line in the record and in the output (the journal, under systemd).
record() {
    local line
    line="$(now) operacion=$OPERATION copia=${SET_ID:--} resultado=$1 detalle=\"$(printf '%s' "$2" | one_line)\""
    echo "$line"
    # A run that fails on its settings may not know where the record is: the line above is in the journal.
    [[ -n "${STATE:-}" && -d "$STATE" && -w "$STATE" ]] || return 0
    # Group members (the administrator) read the record without sudo, like the deployment's.
    (umask 027 && echo "$line" >>"$STATE/copias.log") || true
}

# The run failed: the EXIT trap records the reason, tells healthchecks.io and cleans up. What pg_dump, pg_restore,
# psql or tar print is never recorded or shown: an error of theirs can quote a row. The record names the step
# that failed; to see the error, repeat that step by hand.
die() {
    FAILURE=$*
    echo "ERROR: $*" >&2
    exit 1
}

on_exit() {
    local code=$?
    trap - EXIT
    [[ "$DISPOSABLE" -eq 0 ]] || disposable_down
    [[ -z "$WORK" || ! -d "$WORK" ]] || rm -rf -- "$WORK"
    if [[ "$code" -ne 0 ]]; then
        record fallo "${FAILURE:-unexpected error (exit $code)}"
        signal "$SIGNAL_URL" /fail
    fi
    exit "$code"
}

# start <operation> <name of the variable with its signal URL>: from here on, a run that fails leaves a line in
# the record and tells healthchecks.io, also when what fails is a setting or the disk of the copies. So the
# signals are read before the settings.
start() {
    OPERATION=$1
    trap on_exit EXIT
    load_signals "$SIGNALS"
    SIGNAL_URL=${!2}
    load_settings
    # Somebody else running this by hand (the administrator, root) is not a failed run of the copies: it leaves
    # no line in the record, which only its owner writes, and tells healthchecks.io nothing.
    if [[ ! -O "$STATE" ]]; then
        trap - EXIT
        die "run this as the user of the copies: sudo systemctl start dentasoft-backup.service (or dentasoft-restore-test.service)."
    fi
}

# The lock and the start signal.
begin() {
    require_operator
    # Waited for before the lock is taken, so that a deployment by hand that would start the environment is
    # not held back by this wait.
    source_postgres >/dev/null || die "the PostgreSQL of $PROJECT is not running or does not answer"
    # The lock of the deployment (desplegar.sh, despliegue-automatico.sh): held until this script exits. The
    # poller does not wait for it: it looks again five minutes later.
    [[ -w "$LOCK_FILE" || (! -e "$LOCK_FILE" && -w "$(dirname "$LOCK_FILE")") ]] || die "the lock file $LOCK_FILE cannot be written"
    exec {LOCK_FD}>>"$LOCK_FILE"
    flock --wait 900 "$LOCK_FD" || die "a deployment held the lock for 15 minutes"
    signal "$SIGNAL_URL" /start
    ensure_tools_image
}

# The container of the environment's PostgreSQL, once it answers. A copy that was due while the server was off
# starts with the boot, when the environment may still be starting: it waits for it instead of failing.
source_postgres() {
    local container deadline=$((SECONDS + WAIT_SECONDS))
    while :; do
        container=$(container_of "$PROJECT" postgres)
        if [[ -n "$container" ]] && docker exec "$container" pg_isready --quiet >/dev/null 2>&1; then
            echo "$container"
            return 0
        fi
        [[ "$SECONDS" -lt "$deadline" ]] || return 1
        sleep 2
    done
}

list_sets() {
    find "$DESTINATION" -mindepth 1 -maxdepth 1 -type d -printf '%f\n' | { grep -E "$SET_PATTERN" || true; } | sort -r
}

# is_age_file <file>: not empty and with the header of an age file.
is_age_file() {
    [[ -s "$1" && "$(head -c ${#AGE_HEADER} "$1")" == "$AGE_HEADER" ]]
}

# dump <container> <database>: a pg_dump archive on stdout. Custom format: compressed, and what pg_restore reads.
dump() {
    docker exec "$1" pg_dump --username postgres --no-password --format custom --dbname "$2"
}

# volume_tool <command...>: a tools container that reads Caddy's volume. Root without capabilities other than
# reading other users' files, no network, nothing writable.
volume_tool() {
    docker run "${SANDBOX[@]}" --user 0:0 --cap-add DAC_READ_SEARCH \
        --volume "$CADDY_VOLUME:/origen:ro" "$TOOLS_IMAGE" "$@"
}

# The copies to keep, newest first: the newest of each of the last KEEP_DAILY days that have one, and the newest
# of each of the last KEEP_WEEKLY ISO weeks that have one (the semantics of restic and borg).
sets_to_keep() {
    local name day week keep
    local -A days=() weeks=()
    while IFS= read -r name; do
        day=${name%%T*}
        week=$(date -u -d "$day" +%G-%V)
        keep=0
        if [[ -z "${days[$day]:-}" && ${#days[@]} -lt $KEEP_DAILY ]]; then
            days[$day]=1
            keep=1
        fi
        if [[ -z "${weeks[$week]:-}" && ${#weeks[@]} -lt $KEEP_WEEKLY ]]; then
            weeks[$week]=1
            keep=1
        fi
        [[ "$keep" -eq 0 ]] || echo "$name"
    done < <(list_sets)
}

# Sets PRUNED to the number of copies removed.
prune() {
    local name keep
    PRUNED=0
    keep=$(sets_to_keep)
    # Never down to nothing: the copy just made is always in the list.
    grep -q -x -F -e "$SET_ID" <<<"$keep" || die "the new copy is not among the copies to keep: nothing was pruned"
    while IFS= read -r name; do
        grep -q -x -F -e "$name" <<<"$keep" && continue
        [[ -d "$DESTINATION/$name" && ! -L "$DESTINATION/$name" ]] || continue
        rm -rf -- "${DESTINATION:?}/$name"
        PRUNED=$((PRUNED + 1))
    done < <(list_sets)
}

copiar() {
    local source db file fingerprint free manifest
    start copia HC_BACKUP
    begin

    # A copy is named after its second. The restore test asks for a copy of its own, which can start in the second
    # the previous copy ended: that one waits for the next second. Nothing else writes here while the lock is held.
    SET_ID=$(date -u +%Y-%m-%dT%H%M%SZ)
    if [[ -e "$DESTINATION/$SET_ID" ]]; then
        sleep 1
        SET_ID=$(date -u +%Y-%m-%dT%H%M%SZ)
    fi
    [[ ! -e "$DESTINATION/$SET_ID" ]] || die "the copy $SET_ID already exists"
    free=$(df --output=avail -m "$DESTINATION" | tail -n 1 | tr -d ' ')
    [[ "$free" -ge "$MIN_FREE_MB" ]] || die "only $free MB free in the destination (minimum $MIN_FREE_MB)"
    source=$(source_postgres) || die "the PostgreSQL of $PROJECT is not running or does not answer"
    docker volume inspect "$CADDY_VOLUME" >/dev/null 2>&1 || die "the volume $CADDY_VOLUME does not exist"

    # Leftovers of a run that was killed: nothing else writes here while the lock is held.
    find "$DESTINATION" -mindepth 1 -maxdepth 1 -type d -name '.en-curso-*' -exec rm -rf -- {} +
    WORK=$DESTINATION/.en-curso-$SET_ID
    mkdir -m 750 "$WORK"

    manifest="copia=$SET_ID"$'\n'"proyecto=$PROJECT"
    for db in "${DATABASES[@]}"; do
        # Before the dump, with the lock held: no migration runs in between.
        manifest+=$'\n'$(facts "$source" "$db" 2>/dev/null) || die "the facts of $db could not be read"
        file=$WORK/$db.dump.age
        dump "$source" "$db" 2>/dev/null | encrypt "$RECIPIENT" >"$file" 2>/dev/null || die "the dump of $db failed"
        is_age_file "$file" || die "the dump of $db is not an age file"
    done

    fingerprint=$(volume_tool sha256sum "/origen/$CA_CERTIFICATE" 2>/dev/null | cut -d' ' -f1) ||
        die "Caddy's root certificate could not be read from $CADDY_VOLUME"
    [[ "$fingerprint" =~ ^[0-9a-f]{64}$ ]] || die "Caddy's root certificate is not in $CADDY_VOLUME"
    manifest+=$'\n'"caddy.raiz_sha256=$fingerprint"
    file=$WORK/caddy-data.tar.age
    # tar and age in the same container: the authority's private key never leaves it in clear.
    # shellcheck disable=SC2016  # expanded by the bash of the container, not by this one
    volume_tool bash -o pipefail -c 'tar --create --file - --directory /origen . | age --encrypt --recipient "$1"' \
        copia "$RECIPIENT" >"$file" 2>/dev/null || die "the archive of $CADDY_VOLUME failed"
    is_age_file "$file" || die "the archive of $CADDY_VOLUME is not an age file"

    file=$WORK/manifiesto.txt.age
    printf '%s\n' "$manifest" | encrypt "$RECIPIENT" >"$file" 2>/dev/null || die "the manifest could not be encrypted"
    is_age_file "$file" || die "the manifest is not an age file"

    (cd "$WORK" && sha256sum -- *.age >SHA256SUMS) || die "the sums could not be written"
    sync -f "$WORK" 2>/dev/null || true
    mv -- "$WORK" "$DESTINATION/$SET_ID"
    WORK=""

    prune
    record ok "$(du -sk "$DESTINATION/$SET_ID" | cut -f1) kB, $(list_sets | wc -l) copies kept, $PRUNED pruned"
    signal "$SIGNAL_URL"
}

# check_set <name>: its sums match and every file is an age file.
check_set() {
    local dir=$DESTINATION/$1 name
    [[ -s "$dir/SHA256SUMS" ]] || return 1
    (cd "$dir" && sha256sum --check --quiet --strict SHA256SUMS) >/dev/null 2>&1 || return 1
    for name in "${DATABASES[@]/%/.dump.age}" caddy-data.tar.age manifiesto.txt.age; do
        grep -q -E "^[0-9a-f]{64} [ *]$name\$" "$dir/SHA256SUMS" || return 1
        is_age_file "$dir/$name" || return 1
    done
}

verificar() {
    local name newest age_hours count=0 source db expected actual
    start verificacion HC_RESTORE_TEST
    begin

    newest=$(list_sets | head -n 1)
    [[ -n "$newest" ]] || die "there is no copy in $DESTINATION"
    SET_ID=$newest
    age_hours=$((($(date -u +%s) - $(date -u -d "${newest:0:10} ${newest:11:2}:${newest:13:2}:${newest:15:2}" +%s)) / 3600))
    [[ "$age_hours" -le "$MAX_AGE_HOURS" ]] || die "the newest copy is $age_hours hours old (maximum $MAX_AGE_HOURS)"
    while IFS= read -r name; do
        check_set "$name" || die "the copy $name does not match its sums or is incomplete"
        count=$((count + 1))
    done < <(list_sets)

    # The restore: a dump taken now, the same way as `copiar`, into a PostgreSQL that is removed afterwards.
    source=$(source_postgres) || die "the PostgreSQL of $PROJECT is not running or does not answer"
    DISPOSABLE=1
    disposable_up
    for db in "${DATABASES[@]}"; do
        expected=$(facts "$source" "$db" 2>/dev/null) || die "the facts of $db could not be read"
        dump "$source" "$db" 2>/dev/null | restore_database "$db" >/dev/null 2>&1 || die "$db could not be restored"
        actual=$(facts "$(disposable_container)" "$db" 2>/dev/null) || die "the restored $db could not be read"
        [[ "$expected" == "$actual" ]] || die "the restored $db differs from the original"
    done
    disposable_down
    DISPOSABLE=0

    record ok "sums match in $count copies, newest $age_hours h old; both databases restored and equal"
    signal "$SIGNAL_URL"
}

estado() {
    local name
    load_settings
    echo "Destination: $DESTINATION"
    while IFS= read -r name; do
        printf '  %s  %6s kB\n' "$name" "$(du -sk "$DESTINATION/$name" | cut -f1)"
    done < <(list_sets)
    [[ -n "$(list_sets)" ]] || echo "  (no copy yet)"
    echo "Record ($STATE/copias.log), last lines:"
    if [[ -r "$STATE/copias.log" ]]; then tail -n 8 "$STATE/copias.log" | sed 's/^/  /'; else echo "  (empty)"; fi
}

# The whole file is read before anything runs: a deployment that replaces it cannot change a run in progress.
main() {
    [[ $# -eq 1 ]] || { usage >&2; exit 2; }
    case "$1" in
        copiar) copiar ;;
        verificar) verificar ;;
        estado) estado ;;
        -h | --help) usage ;;
        *)
            usage >&2
            exit 2
            ;;
    esac
}

main "$@"
