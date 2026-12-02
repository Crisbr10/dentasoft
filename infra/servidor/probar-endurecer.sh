#!/usr/bin/env bash
# Tests infra/servidor/endurecer.sh for real, in two disposable Ubuntu 24.04 containers on their own Docker network:
# a "server" with systemd, sshd and sudo, and a "client" that reaches it over SSH with a key generated for the test.
# Nothing outside those containers is touched, and they are removed at the end.
#
# It checks that:
#   - the prechecks refuse a wrong --red-local, root and a session from outside the network, changing nothing;
#   - --dry-run changes nothing;
#   - a run that nobody confirms is rolled back by itself, and a session that was already open cannot confirm it;
#   - a run that cannot finish (another sshd file wins) is rolled back at once;
#   - a confirmed run leaves SSH with key only, ufw with the single SSH rule, fail2ban and the automatic updates;
#   - an SSH session opened before the changes survives them;
#   - a second run changes nothing, and rules added by hand are reported, never deleted.
#
# The server container is privileged: systemd and ufw need it. It needs Docker and Internet access (apt).
#
# Usage, from the repository root:
#   bash infra/servidor/probar-endurecer.sh
set -euo pipefail
# Git Bash on Windows would turn the container paths (/home/…) of docker commands into Windows paths.
export MSYS_NO_PATHCONV=1

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
readonly IMAGE=dentasoft-endurecer-prueba
readonly RUN_ID="endurecer-prueba-$$"
readonly NETWORK=$RUN_ID
readonly SERVER="$RUN_ID-servidor"
readonly CLIENT="$RUN_ID-cliente"
readonly ADMIN=operador
readonly SCRIPT="/home/$ADMIN/endurecer.sh"
readonly KEY=/root/.ssh/id_ed25519
readonly SELF_KEY=a-si-mismo
readonly STATE_DIR=/var/lib/dentasoft-endurecer
readonly DROPIN=/etc/ssh/sshd_config.d/00-dentasoft.conf
readonly OTHER_PORT=8080
# In the server: the test creates it once the changes are applied. In the client: what the earlier session answered.
readonly CHANGES_APPLIED=/tmp/cambios-aplicados
readonly EARLIER_SESSION_OUTPUT=/tmp/sesion-anterior.txt
readonly SSH_OPTIONS=(-o BatchMode=yes -o StrictHostKeyChecking=accept-new -o ConnectTimeout=5
    -o ControlMaster=no -o ControlPath=none)

PASSED=0
OUTPUT=""
SERVER_IP=""
CLIENT_IP=""
SUBNET=""

cleanup() {
    docker rm -f "$SERVER" "$CLIENT" >/dev/null 2>&1 || true
    docker network rm "$NETWORK" >/dev/null 2>&1 || true
}
trap cleanup EXIT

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
# check <what> <command…>: the command must succeed. check_not: it must fail.
check() {
    local what=$1
    shift
    if "$@" >/dev/null 2>&1; then pass "$what"; else fail "$what"; fi
}
check_not() {
    local what=$1
    shift
    if "$@" >/dev/null 2>&1; then fail "$what"; else pass "$what"; fi
}
output_has() { [[ "$OUTPUT" == *"$1"* ]]; }

# As root inside each container, without SSH.
server() { docker exec "$SERVER" "$@"; }
client() { docker exec "$CLIENT" "$@"; }

# A new SSH connection from the client, with the key only. The arguments are the remote command line.
remote() { client ssh "${SSH_OPTIONS[@]}" -i "$KEY" -o PreferredAuthentications=publickey "$ADMIN@$SERVER_IP" "$@"; }

# Runs endurecer.sh over a new SSH connection and keeps what it printed in OUTPUT. True when it succeeded.
harden() {
    local status=0
    OUTPUT=$(remote "sudo bash $SCRIPT $*" 2>&1) || status=$?
    return "$status"
}

# What the server offers to a client that presents nothing: "publickey", "publickey,password"…
offered_logins() {
    client ssh "${SSH_OPTIONS[@]}" -o PreferredAuthentications=none -o PubkeyAuthentication=no "$ADMIN@$SERVER_IP" true 2>&1 \
        | sed -n 's/.*Permission denied (\(.*\))\..*/\1/p'
}
password_login_offered() { [[ "$(offered_logins)" == *password* ]]; }
only_key_login_offered() { [[ "$(offered_logins)" == publickey ]]; }

other_port_reachable() { client nc -z -w 3 "$SERVER_IP" "$OTHER_PORT"; }
earlier_session_waiting() { server pgrep -u "$ADMIN" -f "$CHANGES_APPLIED"; }
earlier_session_output() { client cat "$EARLIER_SESSION_OUTPUT" 2>/dev/null || true; }
# The script announces each change right before making it, so the order of its output is the order of the changes.
ssh_rule_announced_before_enabling() { [[ "$OUTPUT" == *"change  add the rule: SSH"*"change  enable ufw"* ]]; }
rollback_timer_active() { server systemctl is-active --quiet dentasoft-endurecer-revertir.timer; }
ufw_active() { [[ "$(server ufw status 2>/dev/null | head -n 1)" == "Status: active" ]]; }
ufw_rules() { server ufw show added 2>/dev/null | grep '^ufw ' || true; }
only_the_ssh_rule() { [[ "$(ufw_rules)" == "ufw allow from $SUBNET to any port 22 proto tcp" ]]; }
no_ufw_rules() { [[ -z "$(ufw_rules)" ]]; }
# The whole output is read before searching: with pipefail, `sshd -T | grep -q` fails when grep finds the line and
# leaves before sshd has finished writing.
sshd_reports() {
    local effective
    effective=$(server sshd -T 2>/dev/null) || return 1
    grep -Fxq "$1" <<<"$effective"
}

# Everything the script may change: /etc, its own state, groups, packages and enabled units.
snapshot() {
    server bash -c "{
        find /etc $STATE_DIR -xdev \( -type f -o -type l \) -printf '%p %m %u:%g %l\n'
        find /etc -xdev -type f -exec sha256sum {} +
        getent group
        dpkg-query -W
        systemctl list-unit-files --no-legend --type=service,timer,socket --state=enabled
    } 2>/dev/null | sort | sha256sum"
}

# refuses <what> <expected message> <endurecer.sh options…>
refuses() {
    local what=$1 message=$2
    shift 2
    if harden "$@"; then fail "$what: the script did not refuse"; fi
    output_has "$message" || fail "$what: the script did not say: $message"
    pass "$what"
}

step "Containers"
# The base image is the tag, not a digest: it must be the Ubuntu the script targets, the image is only used by this
# test, and a digest would only go stale.
docker build -q -t "$IMAGE" - >/dev/null <<'EOF'
FROM ubuntu:24.04
RUN apt-get update \
    && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
        systemd systemd-sysv dbus openssh-server openssh-client sudo iproute2 netcat-openbsd ca-certificates \
    && rm -rf /var/lib/apt/lists/*
CMD ["/sbin/init"]
EOF
docker network create "$NETWORK" >/dev/null
SUBNET=$(docker network inspect -f '{{(index .IPAM.Config 0).Subnet}}' "$NETWORK")
docker run -d --name "$SERVER" --network "$NETWORK" --privileged --tmpfs /run --tmpfs /run/lock "$IMAGE" >/dev/null
docker run -d --name "$CLIENT" --network "$NETWORK" "$IMAGE" sleep infinity >/dev/null
SERVER_IP=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$SERVER")
CLIENT_IP=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$CLIENT")
for _ in $(seq 1 30); do
    state=$(server systemctl is-system-running 2>/dev/null || true)
    if [[ "$state" == running || "$state" == degraded ]]; then break; fi
    sleep 2
done
[[ "$state" == running || "$state" == degraded ]] || fail "systemd did not start in the server container ($state)"

client bash -c "mkdir -p /root/.ssh && ssh-keygen -q -t ed25519 -N '' -f $KEY"
public_key=$(client cat "$KEY.pub")
server bash -c "
    set -e
    useradd -m -s /bin/bash -G sudo $ADMIN
    echo '$ADMIN ALL=(ALL) NOPASSWD:ALL' >/etc/sudoers.d/$ADMIN
    groupadd docker
    install -d -m 0700 -o $ADMIN -g $ADMIN /home/$ADMIN/.ssh
    echo '$public_key' >/home/$ADMIN/.ssh/authorized_keys
    chown $ADMIN:$ADMIN /home/$ADMIN/.ssh/authorized_keys
    chmod 0600 /home/$ADMIN/.ssh/authorized_keys
    systemd-run --quiet --unit=otro-puerto nc -lk $OTHER_PORT
"
# A second key, kept on the server, lets the administration user log in from the server to itself.
server su - "$ADMIN" -c "ssh-keygen -q -t ed25519 -N '' -f ~/.ssh/$SELF_KEY && cat ~/.ssh/$SELF_KEY.pub >>~/.ssh/authorized_keys"
docker exec -i "$SERVER" tee "$SCRIPT" <"$HERE/endurecer.sh" >/dev/null
echo "  server and client on $SUBNET"

step "Before: the server is as installed"
check "the key logs in" remote true
check "sshd offers password login" password_login_offered
check "another port is reachable from the network" other_port_reachable
before=$(snapshot)

step "The prechecks refuse, and change nothing"
refuses "a network open to everyone" "must be an IPv4 network" --usuario "$ADMIN" --red-local 0.0.0.0/0
refuses "a public network" "must be a private network" --usuario "$ADMIN" --red-local 198.51.100.0/24
refuses "an address that is not the start of the network" "is not the network address" --usuario "$ADMIN" --red-local "$SERVER_IP/16"
refuses "a network the session does not come from" "outside --red-local" --usuario "$ADMIN" --red-local 10.250.0.0/24
refuses "root as the administration user" "cannot be root" --usuario root --red-local "$SUBNET"
OUTPUT=$(server bash "$SCRIPT" --usuario "$ADMIN" --red-local "$SUBNET" 2>&1) && fail "root without sudo: the script did not refuse"
check "root without sudo" output_has "run it with sudo from the user"
check "nothing changed" test "$(snapshot)" = "$before"

step "--dry-run changes nothing"
check "the dry run succeeds" harden --usuario "$ADMIN" --red-local "$SUBNET" --dry-run
check "it saw that the session logged in with the key" output_has "ok      this SSH session logged in with a public key"
check "it announces the SSH rule" output_has "would   add the rule: SSH (22/tcp) from $SUBNET"
check "it announces the sshd file" output_has "would   write $DROPIN"
check "it announces the rollback" output_has "would   schedule the rollback of ufw and SSH in 300 s"
check "it says nothing was changed" output_has "Nothing was changed."
check "nothing changed" test "$(snapshot)" = "$before"

step "A run that nobody confirms is rolled back"
# A session opened BEFORE the changes. It waits for them, tries to confirm and tells the client: its answer reaching
# the client proves that the session survived the changes, and the script must have refused it.
docker exec -d "$CLIENT" bash -c "ssh ${SSH_OPTIONS[*]} -i $KEY $ADMIN@$SERVER_IP \
    'until [ -e $CHANGES_APPLIED ]; do sleep 1; done; sudo bash $SCRIPT --confirmar; echo earlier_confirm=\$?' \
    >$EARLIER_SESSION_OUTPUT 2>&1"
for _ in $(seq 1 10); do
    if earlier_session_waiting >/dev/null 2>&1; then break; fi
    sleep 1
done
check "a session is open before the changes" earlier_session_waiting
# The network is the client alone, as a /32: ufw writes that rule without the prefix.
OUTPUT=$(remote "sudo bash $SCRIPT --usuario $ADMIN --red-local $CLIENT_IP/32 --espera-reversion 60; echo run=\$?
    sudo bash $SCRIPT --confirmar; echo confirm=\$?" 2>&1) || true
check "the run succeeds, with a /32 network" output_has "run=0"
check "it adds the SSH rule before enabling ufw" ssh_rule_announced_before_enabling
check "it warns about the automatic rollback" output_has "ROLLED BACK automatically in 60 s"
check "the session that applied the changes cannot confirm them" output_has "confirm=1"
check "and it is told why" output_has "confirm from a NEW session"
server touch "$CHANGES_APPLIED"
for _ in $(seq 1 15); do
    if [[ "$(earlier_session_output)" == *earlier_confirm=* ]]; then break; fi
    sleep 1
done
OUTPUT=$(earlier_session_output)
check "the session opened before the changes survived them" output_has "earlier_confirm="
check "and it cannot confirm them either" output_has "earlier_confirm=1"
check "and it is told why" output_has "confirm from a NEW session"
check "a new session logs in with the key" remote true
check "sshd offers the key only" only_key_login_offered
check "ufw is active" ufw_active
check_not "the other port is no longer reachable" other_port_reachable
check "the rollback is scheduled" rollback_timer_active
OUTPUT=""
for _ in $(seq 1 45); do
    if server test -f "$STATE_DIR/revertido"; then break; fi
    sleep 2
done
check "the rollback ran by itself" server test -f "$STATE_DIR/revertido"
check_not "the sshd file is gone" server test -e "$DROPIN"
check "sshd offers password login again" password_login_offered
check_not "ufw is inactive again" ufw_active
check "ufw has no rules" no_ufw_rules
check "the other port is reachable again" other_port_reachable
check "the key still logs in" remote true
if harden --confirmar; then fail "--confirmar after a rollback did not fail"; fi
check "--confirmar says the changes were rolled back" output_has "the changes were rolled back at"

step "A run that cannot finish is rolled back at once"
# A file that sshd reads before the script's own keeps password logins on: the script must not reload sshd, and must
# undo what it had already changed in ufw without waiting for the timer.
server bash -c "echo 'PasswordAuthentication yes' >/etc/ssh/sshd_config.d/00-a.conf"
if harden --usuario "$ADMIN" --red-local "$SUBNET"; then fail "the run did not fail with a conflicting sshd file"; fi
check "it says why" output_has "another file or a Match block sets them"
check "it rolls back at once" output_has "Rolled back."
check_not "ufw is inactive again" ufw_active
check "ufw has no rules" no_ufw_rules
check_not "the sshd file is gone" server test -e "$DROPIN"
check_not "no rollback is left scheduled" rollback_timer_active
check "sshd still offers password login" password_login_offered
check "the key still logs in" remote true
server rm /etc/ssh/sshd_config.d/00-a.conf

step "A confirmed run stays"
check "the run succeeds" harden --usuario "$ADMIN" --red-local "$SUBNET" --espera-reversion 120
check "it warns about the automatic rollback" output_has "ROLLED BACK automatically in 120 s"
# A new login, but from the server to itself: it does not go through the firewall rule.
OUTPUT=$(remote "ssh ${SSH_OPTIONS[*]} -i ~/.ssh/$SELF_KEY $ADMIN@127.0.0.1 \
    'sudo bash $SCRIPT --confirmar; echo loopback_confirm=\$?'" 2>&1) || true
check "a login from the server to itself cannot confirm" output_has "loopback_confirm=1"
check "and it is told why" output_has "confirm from a session that comes from the local network"
check "the rollback is still scheduled" rollback_timer_active
check "a new session confirms" harden --confirmar
check "it says so" output_has "Confirmed:"
check_not "the rollback is cancelled" rollback_timer_active
check_not "the saved state is gone" server test -e "$STATE_DIR"
check "sshd: no passwords" sshd_reports "passwordauthentication no"
check "sshd: no keyboard-interactive" sshd_reports "kbdinteractiveauthentication no"
check "sshd: no root login" sshd_reports "permitrootlogin no"
check "sshd offers the key only" only_key_login_offered
check "the key logs in" remote true
check "ufw is active" ufw_active
check "ufw denies incoming and allows outgoing by default" \
    server bash -c "ufw status verbose | grep -Fq 'Default: deny (incoming), allow (outgoing)'"
check "the only rule is SSH from the network" only_the_ssh_rule
check_not "the other port is no longer reachable" other_port_reachable
check "the administration user is in the group docker" server bash -c "id -nG $ADMIN | tr ' ' '\n' | grep -Fxq docker"
check "fail2ban has the jail sshd" server fail2ban-client status sshd
check "the jail is the one the script writes" server grep -Fxq "backend = systemd" /etc/fail2ban/jail.d/dentasoft.local
check "automatic updates are on" server bash -c "apt-config dump | grep -Fxq 'APT::Periodic::Unattended-Upgrade \"1\";'"
# The package turns the updates on by itself; this value only comes from the script's file.
check "automatic reboot is off" server bash -c "apt-config dump | grep -Fxq 'Unattended-Upgrade::Automatic-Reboot \"false\";'"

step "A second run changes nothing"
hardened=$(snapshot)
check "the run succeeds" harden --usuario "$ADMIN" --red-local "$SUBNET"
check "it made no change" output_has "Done: 0 change(s) made, 0 warning(s)."
check_not "it scheduled no rollback" output_has "ROLLED BACK"
check "nothing changed" test "$(snapshot)" = "$hardened"
check "the dry run succeeds" harden --usuario "$ADMIN" --red-local "$SUBNET" --dry-run
check "it has nothing to change" output_has "Dry run: 0 change(s) would be made, 0 warning(s)."
check "nothing changed" test "$(snapshot)" = "$hardened"

step "Rules added by hand are reported, never deleted"
server ufw allow "$OTHER_PORT/tcp" >/dev/null
check "the run succeeds" harden --usuario "$ADMIN" --red-local "$SUBNET"
check "it warns about the other rule" output_has "ufw allow $OTHER_PORT/tcp"
check "it changed nothing" output_has "Done: 0 change(s) made, 1 warning(s)."
check "the rule is still there" server bash -c "ufw show added | grep -Fxq 'ufw allow $OTHER_PORT/tcp'"

printf '\n%s checks passed.\n' "$PASSED"
