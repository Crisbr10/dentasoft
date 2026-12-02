#!/usr/bin/env bash
# Hardens the home server that hosts the test environment (M03-T01). Ubuntu 24.04 only. Idempotent: a second run
# changes nothing. Documentation: docs/operaciones/servidor-de-casa.md.
#
#   1. Prechecks. If one fails, nothing is changed.
#   2. Packages: ufw, fail2ban, unattended-upgrades.
#   3. The administration user joins the group docker.
#   4. Automatic security updates, without automatic reboot.
#   5. fail2ban with the jail sshd.
#   6. Automatic rollback scheduled, only when 7 or 8 have something to change.
#   7. ufw: the SSH rule for the local network first, then deny incoming, then enable.
#   8. SSH: key only and no root login, in its own drop-in file. sshd is reloaded, never restarted, so the open
#      sessions stay.
#
# Steps 7 and 8 can lock the administrator out, so they are undone automatically after --espera-reversion seconds
# unless a NEW session runs --confirmar. A session that was already open, such as the one that applied the changes,
# cannot confirm them: only a login made afterwards proves that the firewall and sshd still let the administrator in.
# If the run stops before finishing the ufw and SSH changes, the rollback runs at once.
#
# Nothing here names a host, an address or a user: they are parameters (ADR 0006).
#
# Usage, on the server, from the administration user:
#   sudo bash endurecer.sh --usuario <user> --red-local <CIDR> --dry-run    shows what would change, changes nothing
#   sudo bash endurecer.sh --usuario <user> --red-local <CIDR>              applies it
#   sudo bash endurecer.sh --confirmar                                      from a new session: keeps the changes
#   sudo bash endurecer.sh --revertir                                       undoes the ufw and SSH changes now
set -euo pipefail
# The output of ufw, sshd and systemctl is parsed: it must not be translated.
export LC_ALL=C LANG=C

readonly SSH_PORT=22
readonly STATE_DIR=/var/lib/dentasoft-endurecer
readonly SSHD_CONFIG=/etc/ssh/sshd_config
readonly SSHD_DROPIN=/etc/ssh/sshd_config.d/00-dentasoft.conf
readonly F2B_JAIL=/etc/fail2ban/jail.d/dentasoft.local
readonly APT_CONF=/etc/apt/apt.conf.d/99dentasoft-unattended-upgrades
readonly ROLLBACK_UNIT=dentasoft-endurecer-revertir
# fail2ban on Ubuntu reads the journal (python3-systemd) and bans with nftables.
readonly PACKAGES=(ufw fail2ban python3-systemd nftables unattended-upgrades)
# --red-local must be inside one of these (RFC 1918): the SSH rule can never open the port to the Internet.
readonly PRIVATE_BLOCKS=(10.0.0.0/8 172.16.0.0/12 192.168.0.0/16)

readonly MANAGED_HEADER="# Managed by infra/servidor/endurecer.sh of Dentasoft (M03-T01). Do not edit: change the script and run it again."
# sshd keeps the first value it reads for each option, and sshd_config includes sshd_config.d/*.conf at its top in
# alphabetical order: the prefix 00- makes this file win over, for example, 50-cloud-init.conf.
readonly SSHD_DROPIN_CONTENT="$MANAGED_HEADER
PasswordAuthentication no
KbdInteractiveAuthentication no
PermitRootLogin no
PubkeyAuthentication yes"
readonly SSHD_WANTED="kbdinteractiveauthentication no
passwordauthentication no
permitrootlogin no
pubkeyauthentication yes"
readonly F2B_JAIL_CONTENT="$MANAGED_HEADER
[sshd]
enabled = true
backend = systemd"
# Which origins are upgraded is left to /etc/apt/apt.conf.d/50unattended-upgrades: on Ubuntu, security only.
readonly APT_CONF_CONTENT="// ${MANAGED_HEADER#\# }
APT::Periodic::Update-Package-Lists \"1\";
APT::Periodic::Unattended-Upgrade \"1\";
Unattended-Upgrade::Automatic-Reboot \"false\";"

MODE=apply
DRY_RUN=0
USUARIO=""
RED_LOCAL=""
ROLLBACK_WAIT=300
CLIENT_IP=""
CHANGES=0
WARNINGS=0
ROLLBACK_ARMED=0

usage() {
    cat <<'EOF'
Usage, on the server, from the administration user:
  sudo bash endurecer.sh --usuario <user> --red-local <CIDR> --dry-run
  sudo bash endurecer.sh --usuario <user> --red-local <CIDR> [--espera-reversion <seconds>]
  sudo bash endurecer.sh --confirmar
  sudo bash endurecer.sh --revertir

  --usuario <user>             administration user: the one that runs sudo. Never root.
  --red-local <CIDR>           private IPv4 network that may reach SSH, as its network address: <network>/<prefix>.
  --dry-run                    shows what would change and changes nothing.
  --espera-reversion <seconds> seconds until the ufw and SSH changes are undone if nobody confirms (default 300).
  --confirmar                  from a NEW session: keeps the changes and cancels the automatic rollback.
  --revertir                   undoes the ufw and SSH changes of the last run now.
EOF
}

die() {
    echo "ERROR: $*" >&2
    exit 1
}

usage_error() {
    echo "ERROR: $*" >&2
    usage >&2
    exit 2
}

section() { printf '\n== %s\n' "$*"; }
ok() { printf '  ok      %s\n' "$*"; }
warn() {
    WARNINGS=$((WARNINGS + 1))
    printf '  WARN    %s\n' "$*"
}
# Announces a change. With --dry-run the caller then skips it.
todo() {
    CHANGES=$((CHANGES + 1))
    if ((DRY_RUN)); then printf '  would   %s\n' "$*"; else printf '  change  %s\n' "$*"; fi
}
indent() { sed 's/^/          | /'; }

# --- IPv4 -----------------------------------------------------------------------------------------------------------

is_ipv4() {
    local octet
    [[ "$1" =~ ^(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})$ ]] || return 1
    for octet in "${BASH_REMATCH[@]:1}"; do
        ((octet <= 255)) || return 1
    done
}

ip_to_int() {
    local a b c d
    IFS=. read -r a b c d <<<"$1"
    echo $(((a << 24) | (b << 16) | (c << 8) | d))
}

prefix_mask() { echo $(((0xFFFFFFFF << (32 - $1)) & 0xFFFFFFFF)); }

# ip_in_cidr <ip> <network>/<prefix>
ip_in_cidr() {
    local mask
    mask=$(prefix_mask "${2#*/}")
    (( ($(ip_to_int "$1") & mask) == ($(ip_to_int "${2%/*}") & mask) ))
}

validate_red_local() {
    local network prefix block
    [[ "$RED_LOCAL" =~ ^([0-9.]+)/([1-9][0-9]?)$ ]] \
        || die "--red-local must be an IPv4 network such as <network>/24."
    network=${BASH_REMATCH[1]}
    prefix=${BASH_REMATCH[2]}
    is_ipv4 "$network" || die "--red-local: $network is not an IPv4 address."
    ((prefix <= 32)) || die "--red-local: the prefix must be 32 at most."
    (( ($(ip_to_int "$network") & ~$(prefix_mask "$prefix") & 0xFFFFFFFF) == 0 )) \
        || die "--red-local: $network is not the network address of a /$prefix. Use the address the network starts at."
    for block in "${PRIVATE_BLOCKS[@]}"; do
        if ((prefix >= ${block#*/})) && ip_in_cidr "$network" "$block"; then return 0; fi
    done
    die "--red-local must be a private network (inside ${PRIVATE_BLOCKS[*]}): SSH is never opened to the Internet."
}

# --- The SSH session that runs the script -----------------------------------------------------------------------

parent_pid() { sed -n 's/^PPid:[[:space:]]*//p' "/proc/$1/status" 2>/dev/null; }

# Prints "<pid> <SSH_CONNECTION>" for the first process of the SSH session this script runs in, or nothing on the
# console. sudo removes SSH_CONNECTION from the environment, so it is read from the processes above this one: the
# highest one that has it is the first process of the session.
ssh_session() {
    local pid=$$ value found=""
    while [[ "$pid" =~ ^[0-9]+$ ]] && ((pid > 1)); do
        value=$(tr '\0' '\n' 2>/dev/null <"/proc/$pid/environ" | sed -n 's/^SSH_CONNECTION=//p' | head -n 1) || true
        if [[ -n "$value" ]]; then found="$pid $value"; fi
        pid=$(parent_pid "$pid") || break
    done
    echo "$found"
}

# Prints SSH_CONNECTION ("<client ip> <client port> <server ip> <server port>"), or nothing on the console.
current_ssh_connection() {
    local session
    session=$(ssh_session)
    echo "${session#* }"
}

# Prints the pid of the sshd process that serves this SSH connection: the parent of the session's first process.
# It is created when the connection logs in, so its age is the age of the login.
session_sshd_pid() {
    local session
    session=$(ssh_session)
    [[ -n "$session" ]] || return 0
    parent_pid "${session%% *}"
}

# Prints when a process started, in clock ticks since boot (field 22 of /proc/<pid>/stat).
process_start_ticks() {
    local stat fields
    stat=$(cat "/proc/$1/stat" 2>/dev/null) || return 1
    # The fields after the command name, which may contain spaces: the state is fields[0].
    read -r -a fields <<<"${stat##*) }"
    echo "${fields[19]}"
}

# Now, in the same unit: this must be called as $(now_ticks), whose subshell is a process that has just started.
now_ticks() { process_start_ticks "$BASHPID"; }

boot_id() { cat /proc/sys/kernel/random/boot_id; }

# Prints how the session <user> <client ip> <client port> logged in (publickey, password, keyboard-interactive/pam…),
# or nothing when the journal does not say.
session_login_method() {
    command -v journalctl >/dev/null || return 0
    journalctl -q --no-pager -o cat -t sshd 2>/dev/null \
        | sed -n "s/^Accepted \([^ ]*\) for $1 from $2 port $3 ssh2.*/\1/p" | tail -n 1 || true
}

# --- Checks and changes -------------------------------------------------------------------------------------------

# ensure_file <path> <content>: true when the file was written, or would be with --dry-run.
ensure_file() {
    local path=$1 content=$2
    if [[ -f "$path" && "$(cat "$path")" == "$content" ]]; then
        ok "$path is up to date"
        return 1
    fi
    todo "write $path"
    indent <<<"$content"
    if ((!DRY_RUN)); then
        # Checked here: the callers test the result of this function, which turns errexit off inside it.
        install -m 0644 -o root -g root /dev/stdin "$path" <<<"$content" || die "could not write $path."
    fi
    return 0
}

ensure_enabled_and_running() {
    local unit=$1
    if systemctl is-enabled --quiet "$unit" 2>/dev/null && systemctl is-active --quiet "$unit" 2>/dev/null; then
        ok "$unit is enabled and running"
        return 0
    fi
    todo "enable and start $unit"
    ((DRY_RUN)) || systemctl enable --now --quiet "$unit"
}

rollback_pending() { [[ -f "$STATE_DIR/pendiente" ]]; }

prechecks() {
    local os home keys key_count connection client_port server_port method sshd_dump sshd_ports
    section "Prechecks (if one fails, nothing is changed)"

    # shellcheck source=/dev/null
    os=$(. /etc/os-release && echo "$ID $VERSION_ID")
    [[ "$os" == "ubuntu 24.04" ]] || die "this script is written for Ubuntu 24.04, and this is: $os."
    ok "Ubuntu 24.04"

    [[ "$USUARIO" =~ ^[a-z_][a-z0-9_-]*$ ]] || die "--usuario: $USUARIO is not a valid user name."
    [[ "$USUARIO" != root ]] || die "--usuario cannot be root: the point is not to work as root."
    id -u "$USUARIO" >/dev/null 2>&1 || die "the user $USUARIO does not exist."
    [[ "${SUDO_USER:-}" == "$USUARIO" ]] \
        || die "run it with sudo from the user $USUARIO: that proves it can administer the server once root cannot log in."
    ok "$USUARIO is not root and can use sudo"

    getent group docker >/dev/null || die "the group docker does not exist: install Docker first."

    home=$(getent passwd "$USUARIO" | cut -d: -f6)
    keys="$home/.ssh/authorized_keys"
    [[ -s "$keys" ]] || die "$keys is missing or empty: add the public key before turning passwords off."
    key_count=$(ssh-keygen -l -f "$keys" 2>/dev/null | wc -l) || true
    ((key_count > 0)) || die "$keys has no valid public key."
    ok "$key_count public key(s) in $keys"

    grep -Eq '^[[:space:]]*Include[[:space:]]+/etc/ssh/sshd_config\.d/\*\.conf' "$SSHD_CONFIG" \
        || die "$SSHD_CONFIG does not include /etc/ssh/sshd_config.d/*.conf: the drop-in file would be ignored."
    ok "$SSHD_CONFIG includes sshd_config.d"

    # The firewall rule is for SSH_PORT: with sshd on another port it would close the door on new logins.
    sshd_dump=$(sshd -T 2>/dev/null) || sshd_dump=""
    if [[ -n "$sshd_dump" ]]; then
        sshd_ports=$(grep '^port ' <<<"$sshd_dump" | sort -u) || true
        [[ "$sshd_ports" == "port $SSH_PORT" ]] \
            || die "sshd does not listen on port $SSH_PORT only (${sshd_ports//$'\n'/, }): this script only supports that port."
        ok "sshd listens on port $SSH_PORT"
    else
        warn "sshd -T could not be read, so the port of sshd was not checked: make sure it listens on port $SSH_PORT"
    fi

    validate_red_local
    ok "--red-local $RED_LOCAL is a private network"

    connection=$(current_ssh_connection)
    if [[ -z "$connection" ]]; then
        ok "not an SSH session (console): there is no connection to cut"
    else
        read -r CLIENT_IP client_port _ server_port <<<"$connection"
        [[ "$server_port" == "$SSH_PORT" ]] \
            || die "this SSH session arrived at port $server_port, and the firewall rule is for port $SSH_PORT."
        is_ipv4 "$CLIENT_IP" \
            || die "this SSH session comes from $CLIENT_IP, which is not IPv4: connect over IPv4 from the local network."
        ip_in_cidr "$CLIENT_IP" "$RED_LOCAL" \
            || die "this SSH session comes from $CLIENT_IP, outside --red-local $RED_LOCAL: the firewall would cut it."
        ok "this SSH session comes from inside --red-local"
        method=$(session_login_method "$USUARIO" "$CLIENT_IP" "$client_port")
        case "$method" in
            publickey) ok "this SSH session logged in with a public key" ;;
            "") warn "the journal does not say how this session logged in: check from the client that the key works" ;;
            *) die "this SSH session logged in with $method, not with a key: log in with the key first." ;;
        esac
    fi

    if rollback_pending; then
        ((DRY_RUN)) || die "the last run is waiting to be confirmed: run --confirmar from a new session, or --revertir."
        warn "the last run is waiting to be confirmed (--confirmar from a new session, or --revertir)"
    fi
}

step_packages() {
    local package status missing=()
    section "Packages"
    for package in "${PACKAGES[@]}"; do
        # shellcheck disable=SC2016  # ${Status} is a dpkg-query format field, not a shell variable.
        status=$(dpkg-query -W -f='${Status}' "$package" 2>/dev/null) || true
        if [[ "$status" == "install ok installed" ]]; then ok "$package is installed"; else missing+=("$package"); fi
    done
    ((${#missing[@]})) || return 0
    todo "install ${missing[*]}"
    ((DRY_RUN)) && return 0
    # The lock timeout waits for an automatic update that is running, instead of failing at once.
    apt-get -o DPkg::Lock::Timeout=120 update -qq
    DEBIAN_FRONTEND=noninteractive apt-get -o DPkg::Lock::Timeout=120 install -y -qq "${missing[@]}" >/dev/null
}

step_user() {
    local groups
    section "Administration user"
    groups=$(id -nG "$USUARIO" | tr ' ' '\n')
    if grep -Fxq docker <<<"$groups"; then
        ok "$USUARIO is in the group docker"
        return 0
    fi
    todo "add $USUARIO to the group docker (it applies from its next login)"
    ((DRY_RUN)) || usermod -aG docker "$USUARIO"
}

step_updates() {
    local unit origins
    section "Automatic security updates"
    ensure_file "$APT_CONF" "$APT_CONF_CONTENT" || true
    for unit in apt-daily.timer apt-daily-upgrade.timer; do
        ensure_enabled_and_running "$unit"
    done
    origins=$(apt-config dump Unattended-Upgrade::Allowed-Origins 2>/dev/null | grep -E -- '-(updates|proposed|backports)"' || true)
    if [[ -n "$origins" ]]; then
        warn "unattended-upgrades also installs updates that are not security ones:"
        indent <<<"$origins"
    fi
}

step_fail2ban() {
    local file_changed=0
    section "fail2ban"
    if ensure_file "$F2B_JAIL" "$F2B_JAIL_CONTENT"; then file_changed=1; fi
    if ((file_changed)) && systemctl is-active --quiet fail2ban.service 2>/dev/null; then
        todo "restart fail2ban.service to read the jail"
        ((DRY_RUN)) || systemctl restart fail2ban.service
    fi
    ensure_enabled_and_running fail2ban.service
    ((DRY_RUN)) && return 0
    # fail2ban takes a moment to open its socket after starting.
    for _ in 1 2 3 4 5 6 7 8 9 10; do
        if fail2ban-client status sshd >/dev/null 2>&1; then
            ok "the jail sshd is active"
            return 0
        fi
        sleep 2
    done
    die "fail2ban does not report the jail sshd: see journalctl -u fail2ban."
}

# The rule as `ufw show added` prints it: ufw writes a /32 network as the bare address.
ufw_rule() { echo "ufw allow from ${RED_LOCAL%/32} to any port $SSH_PORT proto tcp"; }

# The rules added by hand, one "ufw …" command per line, whether ufw is active or not.
ufw_added_rules() {
    command -v ufw >/dev/null || return 0
    ufw show added 2>/dev/null | grep '^ufw ' || true
}

ufw_policy() { sed -n "s/^DEFAULT_${1}_POLICY=\"\(.*\)\"\$/\1/p" /etc/default/ufw 2>/dev/null || true; }

ufw_active() {
    local status
    command -v ufw >/dev/null || return 1
    status=$(ufw status 2>/dev/null) || return 1
    [[ "${status%%$'\n'*}" == "Status: active" ]]
}

ufw_needs_change() {
    ! grep -Fxq "$(ufw_rule)" <<<"$(ufw_added_rules)" \
        || [[ "$(ufw_policy INPUT)" != DROP || "$(ufw_policy OUTPUT)" != ACCEPT ]] \
        || ! ufw_active
}

step_ufw() {
    local rule others
    section "Firewall (ufw)"
    rule=$(ufw_rule)

    # The SSH rule goes in before anything else: neither the policy nor the activation can cut the session.
    if grep -Fxq "$rule" <<<"$(ufw_added_rules)"; then
        ok "rule: SSH ($SSH_PORT/tcp) from $RED_LOCAL"
    else
        todo "add the rule: SSH ($SSH_PORT/tcp) from $RED_LOCAL"
        ((DRY_RUN)) || ufw allow from "$RED_LOCAL" to any port "$SSH_PORT" proto tcp >/dev/null
    fi
    if ((!DRY_RUN)) && ! grep -Fxq "$rule" <<<"$(ufw_added_rules)"; then
        die "ufw does not show the SSH rule after adding it: its policy was not changed and it was not enabled."
    fi

    if [[ "$(ufw_policy INPUT)" == DROP ]]; then
        ok "incoming connections are denied by default"
    else
        todo "deny incoming connections by default"
        ((DRY_RUN)) || ufw default deny incoming >/dev/null
    fi
    if [[ "$(ufw_policy OUTPUT)" == ACCEPT ]]; then
        ok "outgoing connections are allowed by default"
    else
        todo "allow outgoing connections by default"
        ((DRY_RUN)) || ufw default allow outgoing >/dev/null
    fi

    if ufw_active; then
        ok "ufw is active"
    else
        todo "enable ufw (after the SSH rule)"
        ((DRY_RUN)) || ufw --force enable >/dev/null
    fi

    # Rules this script did not add are never deleted: it only reports them.
    others=$(grep -Fxv "$rule" <<<"$(ufw_added_rules)" || true)
    if [[ -n "$others" ]]; then
        warn "ufw has other rules. Only SSH from the local network should be open: delete them by hand (ufw status numbered, ufw delete <n>):"
        indent <<<"$others"
    fi
}

# sshd_effective [sshd -T options]: the effective value of the four options, sorted, or false if sshd cannot say.
sshd_effective() {
    local dump
    dump=$(sshd -T "$@" 2>/dev/null) || return 1
    grep -E '^(kbdinteractiveauthentication|passwordauthentication|permitrootlogin|pubkeyauthentication) ' <<<"$dump" | sort
}

# Checked in general and for the administration user, whose value a Match block could change.
sshd_is_hardened() {
    local general for_user
    general=$(sshd_effective) || return 1
    for_user=$(sshd_effective -C "user=$USUARIO,host=localhost,addr=${CLIENT_IP:-127.0.0.1}") || return 1
    [[ "$general" == "$SSHD_WANTED" && "$for_user" == "$SSHD_WANTED" ]]
}

sshd_needs_change() {
    [[ ! -f "$SSHD_DROPIN" || "$(cat "$SSHD_DROPIN")" != "$SSHD_DROPIN_CONTENT" ]] || ! sshd_is_hardened
}

restore_sshd_dropin() {
    if [[ -f "$STATE_DIR/sshd-dropin.previo" ]]; then
        cp -p "$STATE_DIR/sshd-dropin.previo" "$SSHD_DROPIN"
    else
        rm -f "$SSHD_DROPIN"
    fi
}

# sshd -t and -T need this directory, which only exists once ssh.service has started.
ensure_sshd_runtime_dir() { [[ -d /run/sshd ]] || install -d -m 0755 /run/sshd; }

reload_sshd() {
    if systemctl is-active --quiet ssh.service; then
        systemctl reload ssh.service
        ok "sshd reloaded: the open sessions stay"
    else
        ok "sshd is not running: it starts with the new configuration at the next connection"
    fi
}

step_sshd() {
    local file_changed=0 error
    section "SSH (key only, no root login)"
    if ensure_file "$SSHD_DROPIN" "$SSHD_DROPIN_CONTENT"; then file_changed=1; fi

    if ((DRY_RUN)); then
        if ((file_changed)); then
            todo "check it with sshd -t and sshd -T, then reload sshd (never restart: the open sessions stay)"
            echo "          effective now:"
            { sshd_effective || echo "(sshd -T could not read the configuration)"; } | indent
        elif sshd_is_hardened; then
            ok "effective: no passwords, no root login, keys allowed"
        else
            warn "$SSHD_DROPIN is in place, but sshd -T does not report the expected values"
        fi
        return 0
    fi

    ensure_sshd_runtime_dir
    if ! error=$(sshd -t 2>&1); then
        die "sshd -t rejects the configuration, sshd was not reloaded: $error"
    fi
    if ! sshd_is_hardened; then
        { sshd_effective || true; } | indent >&2
        die "sshd would not use the expected values (another file or a Match block sets them): sshd was not reloaded."
    fi
    if ((file_changed)); then reload_sshd; fi
    ok "effective: no passwords, no root login, keys allowed"
}

# Nothing here changes anything. Docker publishes container ports with its own rules, before ufw's: a port published
# on every interface is open whatever ufw says.
step_exposure() {
    local listening published
    section "Exposure (informative)"
    listening=$(ss -H -tuln 2>/dev/null | awk '{print $1, $5}' \
        | grep -Ev " (127\.[0-9.]+|\[::1\]|[^ ]*%lo):[0-9]+\$" | grep -Ev ":$SSH_PORT\$" | sort -u || true)
    if [[ -n "$listening" ]]; then
        echo "  info    listening besides SSH; ufw denies them from outside:"
        indent <<<"$listening"
    else
        ok "nothing listens outside loopback besides SSH"
    fi
    command -v docker >/dev/null || return 0
    published=$(docker ps --format '{{.Names}} {{.Ports}}' 2>/dev/null | grep -E '(0\.0\.0\.0|\[::\]|:::)' || true)
    if [[ -n "$published" ]]; then
        warn "containers publish ports on every interface, and Docker bypasses ufw. Publish them on 127.0.0.1:"
        indent <<<"$published"
    fi
}

# --- Automatic rollback of ufw and SSH --------------------------------------------------------------------------

arm_rollback() {
    local self=$1
    section "Automatic rollback"
    rm -rf "$STATE_DIR"
    install -d -m 0700 "$STATE_DIR"
    if ufw_active; then echo yes; else echo no; fi >"$STATE_DIR/ufw-activo"
    tar -C / -cpf "$STATE_DIR/ufw.tar" etc/ufw etc/default/ufw
    if [[ -f "$SSHD_DROPIN" ]]; then cp -p "$SSHD_DROPIN" "$STATE_DIR/sshd-dropin.previo"; fi
    # The timer runs this copy: the rollback still works if the original file is deleted meanwhile.
    install -m 0700 "$self" "$STATE_DIR/endurecer.sh"
    echo "$RED_LOCAL" >"$STATE_DIR/red-local"
    touch "$STATE_DIR/pendiente"

    systemctl stop "$ROLLBACK_UNIT.timer" "$ROLLBACK_UNIT.service" 2>/dev/null || true
    systemctl reset-failed "$ROLLBACK_UNIT.service" 2>/dev/null || true
    if ! systemd-run --quiet --unit="$ROLLBACK_UNIT" --description="Dentasoft: roll back ufw and SSH unless confirmed" \
        --on-active="${ROLLBACK_WAIT}s" --timer-property=AccuracySec=1s \
        /bin/bash "$STATE_DIR/endurecer.sh" --revertir \
        || ! systemctl is-active --quiet "$ROLLBACK_UNIT.timer"; then
        rm -rf "$STATE_DIR"
        die "the automatic rollback could not be scheduled: ufw and SSH were left as they were."
    fi
    ROLLBACK_ARMED=1
    trap roll_back_unfinished_run EXIT
    ok "ufw and SSH will be rolled back in $ROLLBACK_WAIT s unless a new session runs --confirmar"
}

# Runs when the script ends, once the rollback is scheduled. If the run stopped before finishing the ufw and SSH
# changes, whatever stopped it (a check that failed, a command that failed, a signal), the rollback runs now: half of
# the changes are not left in place until the timer fires.
roll_back_unfinished_run() {
    local status=$?
    if [[ ! -f "$STATE_DIR/aplicado" ]] && rollback_pending; then
        # If the session was cut, there is nobody to write to: a failed message must not stop the rollback.
        echo "ERROR: the run stopped before finishing the ufw and SSH changes." >&2 || true
        do_rollback >&2 || status=1
        if ((status == 0)); then status=1; fi
    fi
    exit "$status"
}

do_rollback() {
    local failed=0 lock
    # One rollback at a time: the timer may fire while a manual or an immediate rollback is still running. The second
    # one waits here and then finds nothing left to do. The lock is released when the script ends.
    exec {lock}>/run/dentasoft-endurecer.lock
    flock "$lock"
    if ! rollback_pending; then
        echo "Nothing to roll back."
        return 0
    fi
    echo "Rolling ufw and SSH back to how they were before the last run."

    # The firewall first: it is what can cut a session that already works.
    if [[ "$(cat "$STATE_DIR/ufw-activo")" == no ]]; then
        ufw --force disable >/dev/null || failed=1
    fi
    tar -C / -xpf "$STATE_DIR/ufw.tar" || failed=1
    if [[ "$(cat "$STATE_DIR/ufw-activo")" == yes ]]; then
        ufw reload >/dev/null || failed=1
    fi

    restore_sshd_dropin || failed=1
    ensure_sshd_runtime_dir || failed=1
    if sshd -t 2>/dev/null; then
        if systemctl is-active --quiet ssh.service; then systemctl reload ssh.service || failed=1; fi
    else
        failed=1
    fi

    if ((failed)); then
        # Nobody can confirm a state that is half rolled back. The timer, if it has not fired yet, tries again.
        rm -f "$STATE_DIR/aplicado"
        die "the rollback finished with errors: check ufw and sshd from the console. The saved state stays in $STATE_DIR."
    fi
    systemctl stop "$ROLLBACK_UNIT.timer" 2>/dev/null || true
    find "$STATE_DIR" -mindepth 1 -delete
    date -u +%Y-%m-%dT%H:%M:%SZ >"$STATE_DIR/revertido"
    logger -t dentasoft-endurecer "ufw and SSH rolled back to the state before the last run" 2>/dev/null || true
    echo "Rolled back. The packages, the docker group, fail2ban and the automatic updates stay."
}

do_confirm() {
    local connection applied_boot applied_ticks logged_in client_ip client_port red_local method
    if ! rollback_pending; then
        if [[ -f "$STATE_DIR/revertido" ]]; then
            die "nothing to confirm: the changes were rolled back at $(cat "$STATE_DIR/revertido"). Run the script again."
        fi
        echo "Nothing to confirm."
        return 0
    fi
    [[ -f "$STATE_DIR/aplicado" ]] \
        || die "the last run did not finish applying its changes: wait for the automatic rollback, or run --revertir."
    connection=$(current_ssh_connection)
    # On the console there is nothing to prove. Over SSH, the connection must have logged in after the changes were
    # applied: one that was already open, such as the one that applied them, does not prove that a new login works.
    if [[ -n "$connection" ]]; then
        read -r applied_boot applied_ticks <"$STATE_DIR/aplicado"
        # After a reboot every SSH session is new, and the ticks of the two boots cannot be compared.
        if [[ "$(boot_id)" == "$applied_boot" ]]; then
            logged_in=$(process_start_ticks "$(session_sshd_pid)") || logged_in=""
            if [[ ! "$logged_in" =~ ^[0-9]+$ ]] || ((logged_in <= applied_ticks)); then
                die "confirm from a NEW session, opened after the changes: this one was already open, so it does not prove that a new login works."
            fi
        fi
        read -r client_ip client_port _ <<<"$connection"
        # A login from the server to itself does not go through the firewall rule.
        [[ -f "$STATE_DIR/red-local" ]] \
            || die "the pending run was made with an older version of this script: run --revertir and apply it again."
        red_local=$(cat "$STATE_DIR/red-local")
        if ! is_ipv4 "$client_ip" || ! ip_in_cidr "$client_ip" "$red_local"; then
            die "confirm from a session that comes from the local network ($red_local): this one comes from $client_ip, so it does not prove that the firewall lets you in."
        fi
        method=$(session_login_method "${SUDO_USER:-}" "$client_ip" "$client_port")
        [[ -z "$method" || "$method" == publickey ]] \
            || die "this session logged in with $method, not with a key."
    fi
    systemctl stop "$ROLLBACK_UNIT.timer" 2>/dev/null || true
    rm -rf "$STATE_DIR"
    echo "Confirmed: the ufw and SSH changes stay, and the automatic rollback is cancelled."
}

# --- Main -----------------------------------------------------------------------------------------------------------

main() {
    local self wait_given=0 mode_flags=0
    while (($#)); do
        case "$1" in
            --usuario)
                (($# >= 2)) || usage_error "--usuario needs a value."
                USUARIO=$2
                shift 2
                ;;
            --red-local)
                (($# >= 2)) || usage_error "--red-local needs a value."
                RED_LOCAL=$2
                shift 2
                ;;
            --espera-reversion)
                (($# >= 2)) || usage_error "--espera-reversion needs a value."
                ROLLBACK_WAIT=$2
                wait_given=1
                shift 2
                ;;
            --dry-run)
                DRY_RUN=1
                shift
                ;;
            --confirmar)
                MODE=confirm
                mode_flags=$((mode_flags + 1))
                shift
                ;;
            --revertir)
                MODE=rollback
                mode_flags=$((mode_flags + 1))
                shift
                ;;
            -h | --ayuda | --help)
                usage
                exit 0
                ;;
            *) usage_error "unknown option: $1" ;;
        esac
    done

    if [[ "$MODE" != apply ]]; then
        if ((mode_flags > 1 || DRY_RUN || wait_given)) || [[ -n "$USUARIO$RED_LOCAL" ]]; then
            usage_error "--confirmar and --revertir take no other option."
        fi
    else
        [[ -n "$USUARIO" && -n "$RED_LOCAL" ]] || usage_error "--usuario and --red-local are required."
        if [[ ! "$ROLLBACK_WAIT" =~ ^[1-9][0-9]{1,3}$ ]] || ((ROLLBACK_WAIT > 3600)); then
            usage_error "--espera-reversion must be between 10 and 3600 seconds."
        fi
    fi
    ((EUID == 0)) || die "run it with sudo."

    case "$MODE" in
        confirm)
            do_confirm
            return 0
            ;;
        rollback)
            do_rollback
            return 0
            ;;
    esac

    self=$(readlink -f "${BASH_SOURCE[0]}")
    [[ -f "$self" && "$self" != "$STATE_DIR"/* ]] || die "run the script from its own file, outside $STATE_DIR."

    prechecks
    step_packages
    step_user
    step_updates
    step_fail2ban
    if ufw_needs_change || sshd_needs_change; then
        if ((DRY_RUN)); then
            section "Automatic rollback"
            echo "  would   schedule the rollback of ufw and SSH in $ROLLBACK_WAIT s, before changing them"
        else
            arm_rollback "$self"
        fi
    fi
    step_ufw
    step_sshd
    # From here on a new login goes through the new firewall and the new sshd configuration: --confirmar only
    # accepts sessions that logged in after this moment.
    if ((ROLLBACK_ARMED)); then echo "$(boot_id) $(now_ticks)" >"$STATE_DIR/aplicado"; fi
    step_exposure

    echo
    if ((DRY_RUN)); then
        echo "Dry run: $CHANGES change(s) would be made, $WARNINGS warning(s). Nothing was changed."
        return 0
    fi
    echo "Done: $CHANGES change(s) made, $WARNINGS warning(s)."
    if ((ROLLBACK_ARMED)); then
        cat <<EOF

!! ufw or SSH changed. They are ROLLED BACK automatically in $ROLLBACK_WAIT s unless the changes are confirmed.
   1. Keep this session open.
   2. Open a NEW session with the key and run:   sudo bash $self --confirmar
   3. If the new session cannot log in, run here: sudo bash $self --revertir
EOF
    fi
}

main "$@"
