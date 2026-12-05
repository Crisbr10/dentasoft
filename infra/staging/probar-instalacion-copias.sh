#!/usr/bin/env bash
# Tests of instalar-copias.sh and of the systemd units of the backups (M03-T06, ADR 0025), in a disposable
# container with systemd, as probar-instalacion.sh does for the deployment: the installer runs with a real sudo,
# and the three services run under their real sandbox, as the user dentasoft-deploy.
#
# Docker and curl are fakes inside that container: what copias.sh does with real containers is tested in
# probar-copias.sh. Here the question is what the installer leaves on the server and whether the sandbox of the
# units lets the scripts do their work, and nothing else.
#
#   bash infra/staging/probar-instalacion-copias.sh
set -euo pipefail
export MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL='*'

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
readonly IMAGE=dentasoft-probar-instalacion-copias
RUN_ID=dentasoft-copias-instalacion-$(head -c 4 /dev/urandom | od -An -tx1 | tr -d ' \n')
readonly RUN_ID
readonly SERVER=$RUN_ID
readonly ADMIN=operadora
readonly DEPLOY_USER=dentasoft-deploy
readonly CLONE=/var/lib/dentasoft-deploy/repo
readonly DESTINATION=/mnt/raid1/dentasoft-copias
readonly INSTALLER=/srv/instalar-copias.sh
# A public key with the shape of a real one, and the secret part of the signal URLs, made up on every run.
readonly RECIPIENT=age1qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq
random() { head -c 12 /dev/urandom | od -An -tx1 | tr -d ' \n'; }
HC_HEARTBEAT=$(random) HC_BACKUP=$(random) HC_RESTORE_TEST=$(random) PRIVATE_KEY=AGE-SECRET-KEY-1$(random)
readonly HC_HEARTBEAT HC_BACKUP HC_RESTORE_TEST PRIVATE_KEY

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

server() { docker exec "$SERVER" "$@"; }
server_script() { docker exec -i "$SERVER" bash -euo pipefail -s; }
# put <local file> <path in the server> [mode]
put() { docker exec -i "$SERVER" install -D -m "${3:-644}" /dev/stdin "$2" <"$1"; }
instalar() { server sudo -u "$ADMIN" sudo bash "$INSTALLER" "$@"; }
mode_of() { server stat -c '%a %U:%G' "$1"; }
# What the installer may change, as a list of files with their content: equal before and after means untouched.
snapshot() {
    server bash -c 'find /etc/dentasoft-copias /etc/systemd/system /mnt/raid1 -xdev \( -type f -o -type d \) \
        -printf "%p %m %u:%g\n" 2>/dev/null | sort; find /etc/dentasoft-copias /etc/systemd/system -type f \
        -exec sha256sum {} + 2>/dev/null | sort'
}
# no_secret <what>: no signal URL or private key in the last output.
no_secret() {
    local secret
    for secret in "$HC_HEARTBEAT" "$HC_BACKUP" "$HC_RESTORE_TEST" "$PRIVATE_KEY"; do
        if [[ "$OUTPUT" == *"$secret"* ]]; then
            OUTPUT=""
            fail "$1: the output shows a secret"
        fi
    done
    pass "$1: no secret in the output"
}

cleanup() {
    local code=$?
    trap - EXIT
    docker rm -f -v "$SERVER" >/dev/null 2>&1 || true
    exit "$code"
}
trap cleanup EXIT

step "Container"
# The base image is the tag, not a digest: it must be the Ubuntu of the server, and it is only used by this test.
docker build -q -t "$IMAGE" - >/dev/null <<'EOF'
FROM ubuntu:24.04
RUN apt-get update \
    && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
        systemd systemd-sysv dbus sudo openssl tzdata ca-certificates \
    && rm -rf /var/lib/apt/lists/*
CMD ["/sbin/init"]
EOF
# /mnt/raid1 is its own mount, like the disk of the copies on the server.
docker run -d --name "$SERVER" --privileged --tmpfs /run --tmpfs /run/lock --tmpfs /mnt/raid1 "$IMAGE" >/dev/null
STATE=""
for _ in $(seq 1 30); do
    STATE=$(server systemctl is-system-running 2>/dev/null || true)
    if [[ "$STATE" == running || "$STATE" == degraded ]]; then break; fi
    sleep 2
done
[[ "$STATE" == running || "$STATE" == degraded ]] || fail "systemd did not start in the container ($STATE)"

# The server as instalar-despliegue.sh leaves it: the administrator, the deployment user in the group docker, its
# clone and its state.
server_script <<EOF
useradd -m -s /bin/bash -G sudo $ADMIN
echo '$ADMIN ALL=(ALL) NOPASSWD:ALL' >/etc/sudoers.d/$ADMIN
groupadd docker
useradd --system --home-dir /var/lib/dentasoft-deploy --shell /usr/sbin/nologin -G docker $DEPLOY_USER
install -d -m 750 -o $DEPLOY_USER -g $DEPLOY_USER /var/lib/dentasoft-deploy
install -d -m 2770 -o $DEPLOY_USER -g $DEPLOY_USER /var/lib/dentasoft-deploy/estado
install -d -m 755 -o $DEPLOY_USER -g $DEPLOY_USER $CLONE $CLONE/.git $CLONE/infra $CLONE/infra/staging
EOF
for file in copias.sh copias-comun.sh latido.sh imagenes.env copias/Dockerfile \
    systemd/dentasoft-backup.service systemd/dentasoft-backup.timer \
    systemd/dentasoft-restore-test.service systemd/dentasoft-restore-test.timer \
    systemd/dentasoft-heartbeat.service systemd/dentasoft-heartbeat.timer; do
    put "$HERE/$file" "$CLONE/infra/staging/$file"
done
put "$HERE/../compose.restauracion.yml" "$CLONE/infra/compose.restauracion.yml"
put "$HERE/instalar-copias.sh" "$INSTALLER"
for file in 01-init.sh 02-platform-role.sh; do
    put "$HERE/../postgres/init/$file" "$CLONE/infra/postgres/init/$file"
done
server chown -R "$DEPLOY_USER:$DEPLOY_USER" "$CLONE"

# Docker, faked: it answers what copias.sh and latido.sh ask, and "encrypts" by putting the header of an age
# file in front of what it reads. Every call is kept, to see who ran what.
# The fakes write what they are asked in /dev/shm: under ProtectSystem=strict it is the one place that every
# service can write and this test can read.
server_script <<'EOF'
cat >/usr/local/bin/docker <<'FAKE'
#!/usr/bin/env bash
echo "$(id -un): $*" >>/dev/shm/docker.llamadas
case "$*" in
    info* | "image inspect"* | "volume inspect"* | compose* | "build "*) exit 0 ;;
    "ps "*) echo contenedor1 ;;
    "port "*) ;;
    inspect*Labels*) echo true ;;
    inspect*) echo "running healthy" ;;
    exec*psql*) cat >/dev/null; echo "base.tablas=1" ;;
    exec*pg_dump*) echo "PGDMP volcado de mentira" ;;
    exec*) cat >/dev/null 2>&1 || true ;;
    run*sha256sum*) echo "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef  /origen/root.crt" ;;
    run*) echo "age-encryption.org/v1"; cat 2>/dev/null | wc -c ;;
    *) exit 0 ;;
esac
FAKE
cat >/usr/local/bin/curl <<'FAKE'
#!/usr/bin/env bash
echo "$*" >>/dev/shm/curl.argumentos
cat >>/dev/shm/curl.entrada
FAKE
chmod 755 /usr/local/bin/docker /usr/local/bin/curl
touch /dev/shm/docker.llamadas /dev/shm/curl.argumentos /dev/shm/curl.entrada
chmod 666 /dev/shm/docker.llamadas /dev/shm/curl.argumentos /dev/shm/curl.entrada
EOF
pass "systemd is $STATE, with the deployment installed and these scripts in its clone"

readonly ARGUMENTS=(--destino "$DESTINATION" --montaje /mnt/raid1 --destinatario "$RECIPIENT")

# ---------------------------------------------------------------------------------------------------------------
step "What the installer refuses"
run server bash "$INSTALLER" "${ARGUMENTS[@]}"
expect_refused "root without sudo" "run it with sudo"
BEFORE=$(snapshot)
run instalar --destino "$DESTINATION" --montaje /mnt/raid1 --destinatario "$PRIVATE_KEY"
expect_refused "a private key as the recipient" "is a PRIVATE key"
no_secret "a private key as the recipient"
run instalar --destino /srv/copias --montaje /srv --destinatario "$RECIPIENT"
expect_refused "a destination that is not on its own mount" "is not a mount point"
run instalar --destino /srv/copias --montaje /mnt/raid1 --destinatario "$RECIPIENT"
expect_refused "a destination outside the mount" "must be a directory inside /mnt/raid1"
run instalar --destino '/mnt/raid1/co%pias' --montaje /mnt/raid1 --destinatario "$RECIPIENT"
expect_refused "a destination that systemd would read as a specifier" "without spaces or %"
server ln -s /srv /mnt/raid1/enlace
run instalar --destino /mnt/raid1/enlace/copias --montaje /mnt/raid1 --destinatario "$RECIPIENT"
expect_refused "a destination that leaves the mount through a link" "goes through, a symbolic link"
run instalar --destino /mnt/raid1/enlace --montaje /mnt/raid1 --destinatario "$RECIPIENT"
expect_refused "a destination that is a link" "goes through, a symbolic link"
server rm /mnt/raid1/enlace
run instalar --destino / --montaje / --destinatario "$RECIPIENT"
expect_refused "the system disk" "is the system disk"
server mv "$CLONE/infra/staging/latido.sh" /srv/latido.aparte
run instalar "${ARGUMENTS[@]}"
expect_refused "a clone without the scripts" "does not have infra/staging/latido.sh yet"
server mv /srv/latido.aparte "$CLONE/infra/staging/latido.sh"
same "a refused run changes nothing" "$(snapshot)" "$BEFORE"

step "--dry-run"
run instalar "${ARGUMENTS[@]}" --dry-run
expect_ok "the dry run ends well"
[[ "$OUTPUT" == *"would    create $DESTINATION"*"would    enable and start dentasoft-backup.timer"*"nothing was changed"* ]] ||
    fail "the dry run does not list its steps"
same "the dry run changes nothing" "$(snapshot)" "$BEFORE"

# ---------------------------------------------------------------------------------------------------------------
step "Installation"
run instalar "${ARGUMENTS[@]}"
expect_ok "the installer ends well"
same "the settings, readable by everyone and without secrets" "$(mode_of /etc/dentasoft-copias/copias.env)" "644 root:root"
same "the signals file, for the user of the copies only" "$(mode_of /etc/dentasoft-copias/avisos.env)" "600 $DEPLOY_USER:$DEPLOY_USER"
same "the signals file is created without URLs" "$(server grep -c '_URL=$' /etc/dentasoft-copias/avisos.env)" 3
same "the directory of the copies" "$(mode_of "$DESTINATION")" "750 $DEPLOY_USER:$DEPLOY_USER"
for unit in dentasoft-backup dentasoft-restore-test dentasoft-heartbeat; do
    same "$unit.timer is enabled and active" \
        "$(server systemctl is-enabled "$unit.timer") $(server systemctl is-active "$unit.timer")" "enabled active"
done
run server systemd-analyze verify /etc/systemd/system/dentasoft-backup.service /etc/systemd/system/dentasoft-backup.timer \
    /etc/systemd/system/dentasoft-restore-test.service /etc/systemd/system/dentasoft-restore-test.timer \
    /etc/systemd/system/dentasoft-heartbeat.service /etc/systemd/system/dentasoft-heartbeat.timer
expect_ok "systemd accepts the units"
same "only the backup may write the copies" \
    "$(server systemctl show -p ReadWritePaths --value dentasoft-backup.service) | $(server systemctl show -p ReadWritePaths --value dentasoft-restore-test.service) | $(server systemctl show -p ReadWritePaths --value dentasoft-heartbeat.service)" \
    "/var/lib/dentasoft-deploy $DESTINATION | /var/lib/dentasoft-deploy | "
# systemd adds its own to the list (the working directory, the private /tmp).
for unit in dentasoft-backup dentasoft-restore-test; do
    [[ " $(server systemctl show -p RequiresMountsFor --value "$unit.service") " == *" /mnt/raid1 "* ]] ||
        fail "$unit.service does not wait for the disk of the copies"
    pass "$unit.service waits for the disk of the copies"
done
[[ "$(server systemctl show -p TimersCalendar --value dentasoft-backup.timer)" == *"03:15:00 Europe/Madrid"* ]] ||
    fail "the backup is not scheduled at 03:15 of Europe/Madrid"
pass "the backup is scheduled every night, in the time of Europe/Madrid"
# The heartbeat may already have run, as its user: its timer starts with the installation.
same "the installer itself talks to no container" "$(server grep -c '^root:' /dev/shm/docker.llamadas || true)" 0

same "the weekly check starts with a copy of its own, and waits for it" \
    "$(server systemctl show -p Wants --value dentasoft-restore-test.service | tr ' ' '\n' | grep -c -x dentasoft-backup.service) $(server systemctl show -p After --value dentasoft-restore-test.service | tr ' ' '\n' | grep -c -x dentasoft-backup.service)" "1 1"

step "A second run"
INSTALLED=$(snapshot)
run instalar "${ARGUMENTS[@]}"
expect_ok "the installer ends well again"
[[ "$OUTPUT" == *"Done: 0 change(s)"* ]] || fail "a second run takes steps"
same "a second run changes nothing" "$(snapshot)" "$INSTALLED"
# The administrator fills in the signal URLs: the installer never overwrites them nor shows them.
server_script <<EOF
cat >/etc/dentasoft-copias/avisos.env <<URLS
DENTASOFT_HC_HEARTBEAT_URL=https://hc.test/ping/$HC_HEARTBEAT
DENTASOFT_HC_BACKUP_URL=https://hc.test/ping/$HC_BACKUP
DENTASOFT_HC_RESTORE_TEST_URL=https://hc.test/ping/$HC_RESTORE_TEST
URLS
chmod 644 /etc/dentasoft-copias/avisos.env
EOF
FILLED=$(server sha256sum /etc/dentasoft-copias/avisos.env)
run instalar "${ARGUMENTS[@]}"
expect_ok "the installer runs with the signals filled in"
no_secret "the installer"
same "the signals are kept" "$(server sha256sum /etc/dentasoft-copias/avisos.env)" "$FILLED"
same "and closed again to other users" "$(mode_of /etc/dentasoft-copias/avisos.env)" "600 $DEPLOY_USER:$DEPLOY_USER"
# An optional setting added by hand survives the installer, also when the public key is rotated.
server bash -c 'printf "%s\n" DENTASOFT_BACKUP_KEEP_DAILY=14 "DENTASOFT_BACKUP_KEEP_WEEKLY=8 # two months" >>/etc/dentasoft-copias/copias.env'
run instalar --destino "$DESTINATION" --montaje /mnt/raid1 --destinatario "${RECIPIENT%q}p"
expect_ok "the installer runs with a new public key"
[[ "$OUTPUT" == *"warning  DENTASOFT_BACKUP_KEEP_WEEKLY in /etc/dentasoft-copias/copias.env is not NAME=number"* ]] ||
    fail "a setting that is dropped is not reported"
pass "a setting the installer cannot keep is reported, not dropped in silence"
same "the new key is in the settings, and the optional setting is kept" \
    "$(server grep -c -x -e "DENTASOFT_BACKUP_RECIPIENT=${RECIPIENT%q}p" -e DENTASOFT_BACKUP_KEEP_DAILY=14 /etc/dentasoft-copias/copias.env)" 2
run instalar "${ARGUMENTS[@]}"
expect_ok "the installer runs with the first key again"

# ---------------------------------------------------------------------------------------------------------------
step "The services, under their sandbox"
run server systemctl start dentasoft-backup.service
expect_ok "dentasoft-backup.service runs"
SET=$(server ls "$DESTINATION")
[[ "$SET" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{6}Z$ ]] || fail "the service left no copy in $DESTINATION"
same "the copy belongs to the user of the copies" "$(mode_of "$DESTINATION/$SET")" "750 $DEPLOY_USER:$DEPLOY_USER"
same "it ran as that user, never as root" "$(server cut -d: -f1 /dev/shm/docker.llamadas | sort -u)" "$DEPLOY_USER"
same "the administrator reads the record without sudo" \
    "$(server usermod -aG "$DEPLOY_USER" "$ADMIN" && server sudo -u "$ADMIN" grep -c ' operacion=copia .* resultado=ok ' /var/lib/dentasoft-deploy/estado/copias.log)" 1
run server systemctl start dentasoft-restore-test.service
expect_ok "dentasoft-restore-test.service runs"
same "the check is in the record, after a copy of its own" \
    "$(server grep -c ' operacion=verificacion .* resultado=ok ' /var/lib/dentasoft-deploy/estado/copias.log) $(server grep -c ' operacion=copia .* resultado=ok ' /var/lib/dentasoft-deploy/estado/copias.log)" "1 2"
run server systemctl start dentasoft-heartbeat.service
expect_ok "dentasoft-heartbeat.service runs"
same "the three signals were sent, each to its URL" "$(server sort -u /dev/shm/curl.entrada)" \
    "$(printf 'url = "https://hc.test/ping/%s"\n' "$HC_BACKUP" "$HC_BACKUP/start" "$HC_HEARTBEAT" "$HC_RESTORE_TEST" "$HC_RESTORE_TEST/start" | sort -u)"
same "no signal URL is an argument of curl" "$(server grep -c -e hc.test -e "$HC_BACKUP" /dev/shm/curl.argumentos || true)" 0
run server journalctl --no-pager -u dentasoft-backup.service -u dentasoft-restore-test.service -u dentasoft-heartbeat.service
expect_ok "the journal of the three services can be read"
[[ "$OUTPUT" == *"resultado=ok"* ]] || fail "the journal does not hold the record of the copy"
no_secret "the journal"
# The sandbox is real: the check cannot write where only the backup may.
run server systemd-run --wait --quiet --collect -p User="$DEPLOY_USER" -p ProtectSystem=strict \
    -p ReadWritePaths=/var/lib/dentasoft-deploy touch "$DESTINATION/intruso"
[[ "$CODE" -ne 0 ]] || fail "a service without the destination in ReadWritePaths can write the copies"
pass "a service without the destination among its writable paths cannot write the copies"

echo
echo "All $PASSED checks passed."
