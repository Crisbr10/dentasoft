#!/usr/bin/env bash
# Installs the backups and the heartbeat of the test environment on the home server (M03-T06, ADR 0025): their
# settings, the directory of the copies and the systemd timers. Documentation:
# docs/operaciones/copias-y-monitorizacion.md.
#
#   1. Prechecks. They change nothing. If one fails, the run ends listing every problem it found.
#   2. With --dry-run, it then shows every step it would take, and changes nothing.
#   3. Otherwise it takes the steps. Each one looks first at what is already there: a second run changes nothing.
#
# It needs the automatic deployment installed (instalar-despliegue.sh): the copies run as its user,
# dentasoft-deploy, from its clone, which must already hold these scripts (so: after the pull request that adds
# them is merged and deployed).
#
# What it leaves on the server:
#   - /etc/dentasoft-copias/copias.env (644, root): where the copies go and the PUBLIC key they are encrypted
#     for. No secret goes there;
#   - /etc/dentasoft-copias/avisos.env (600, dentasoft-deploy): the signal URLs of healthchecks.io, which ARE
#     secrets. It is created empty and never overwritten or shown: the administrator fills it in;
#   - the directory of the copies (750, dentasoft-deploy), which must be on its own mount;
#   - three services and their timers (dentasoft-backup, dentasoft-restore-test, dentasoft-heartbeat), copied
#     from the clone, the timers enabled, and a drop-in with the destination for the first two.
#
# It never touches a container, a volume, a database or the firewall, never edits sudoers, and never asks for or
# stores a private key: the private key of the copies must not be on this server at all.
#
# Usage, on the server, from the administration user:
#   sudo bash infra/staging/instalar-copias.sh --destino <dir> --montaje <mount> --destinatario <age1...> --dry-run
#   sudo bash infra/staging/instalar-copias.sh --destino <dir> --montaje <mount> --destinatario <age1...>
set -euo pipefail
# The output of stat, id and systemctl is parsed: it must not be translated.
export LC_ALL=C LANG=C
# What this script creates does not depend on the umask of the session. Every file gets its mode by name.
umask 022

readonly DEPLOY_USER=dentasoft-deploy
readonly DEPLOY_HOME=/var/lib/dentasoft-deploy
readonly CLONE=$DEPLOY_HOME/repo
readonly STATE=$DEPLOY_HOME/estado
readonly CONFIG_DIR=/etc/dentasoft-copias
readonly CONFIG=$CONFIG_DIR/copias.env
readonly SIGNALS=$CONFIG_DIR/avisos.env
readonly UNIT_DIR=/etc/systemd/system
readonly UNIT_SOURCE=$CLONE/infra/staging/systemd
readonly SERVICES=(dentasoft-backup dentasoft-restore-test dentasoft-heartbeat)
# The scripts the units run. Without them in the clone, the timers would only fail.
readonly SCRIPTS=(copias.sh copias-comun.sh latido.sh copias/Dockerfile)
readonly RECIPIENT_PATTERN='^age1[0-9a-z]{58}$'
readonly REQUIRED_TOOLS=(systemctl install stat mountpoint id getent cmp mktemp docker flock curl openssl sha256sum realpath)

DRY_RUN=0
DESTINATION="" MOUNT="" RECIPIENT=""
PROBLEMS=0 WARNINGS=0 CHANGES=0 RELOAD=0

usage() {
    cat <<'EOF'
Usage: sudo bash infra/staging/instalar-copias.sh --destino <dir> --montaje <mount> --destinatario <age1...> [--dry-run]

  --destino        directory of the copies; it is created if missing. It must be inside --montaje
  --montaje        the mount point of the disk of the copies (another disk than the system's)
  --destinatario   the PUBLIC age key the copies are encrypted for (age1...). The private key stays elsewhere
  --dry-run        show every step and change nothing
EOF
}

die() {
    echo "ERROR: $*" >&2
    exit 1
}
section() { printf '\n== %s\n' "$*"; }
ok() { echo "  ok       $*"; }
note() { echo "  note     $*"; }
warn() {
    WARNINGS=$((WARNINGS + 1))
    echo "  warning  $*"
}
problem() {
    PROBLEMS=$((PROBLEMS + 1))
    echo "  PROBLEM  $*"
}
# change <what>: announces a step. The caller takes it only when this is not a dry run.
change() {
    CHANGES=$((CHANGES + 1))
    if [[ "$DRY_RUN" -eq 1 ]]; then echo "  would    $*"; else echo "  change   $*"; fi
}
# is <path> <mode> <owner:group>
is() { [[ "$(stat -c '%a %U:%G' "$1" 2>/dev/null)" == "$2 $3" ]]; }

# ensure_directory <path> <mode> <owner:group>
ensure_directory() {
    local path=$1 mode=$2 owner=$3
    if [[ -d "$path" && ! -L "$path" ]]; then
        if is "$path" "$mode" "$owner"; then
            ok "$path (mode $mode, owner $owner)"
            return
        fi
        change "set $path to mode $mode and owner $owner (it has $(stat -c '%a %U:%G' "$path"))"
    elif [[ -e "$path" || -L "$path" ]]; then
        die "$path exists and is not a directory."
    else
        change "create $path (mode $mode, owner $owner)"
    fi
    [[ "$DRY_RUN" -eq 1 ]] || install -d -m "$mode" -o "${owner%%:*}" -g "${owner##*:}" "$path"
}

# write_file <path> <mode> <owner:group> <content>: written next to the final file and moved over it, so a failed
# run never leaves half a file.
write_file() {
    local path=$1 mode=$2 owner=$3 temporary
    temporary=$(mktemp "$path.XXXXXX")
    printf '%s\n' "$4" >"$temporary"
    chown "$owner" "$temporary"
    chmod "$mode" "$temporary"
    mv -f "$temporary" "$path"
}

# ensure_file <path> <mode> <owner:group> <content>: the file has exactly that content, mode and owner.
ensure_file() {
    local path=$1 mode=$2 owner=$3 content=$4
    if [[ -f "$path" && ! -L "$path" ]] && is "$path" "$mode" "$owner" && [[ "$(cat "$path")" == "$content" ]]; then
        ok "$path"
        return 1
    fi
    change "write $path (mode $mode, owner $owner)"
    [[ "$DRY_RUN" -eq 1 ]] || write_file "$path" "$mode" "$owner" "$content"
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        --destino | --montaje | --destinatario)
            [[ $# -ge 2 ]] || die "$1 needs a value."
            case "$1" in
                --destino) DESTINATION=$2 ;;
                --montaje) MOUNT=$2 ;;
                --destinatario) RECIPIENT=$2 ;;
            esac
            shift 2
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

[[ "$EUID" -eq 0 && -n "${SUDO_USER:-}" && "$SUDO_USER" != root ]] ||
    die "run it with sudo, from the administration user: sudo bash $0 ..."
[[ -n "$DESTINATION" && -n "$MOUNT" && -n "$RECIPIENT" ]] || {
    usage >&2
    die "--destino, --montaje and --destinatario are required."
}
MISSING=()
for tool in "${REQUIRED_TOOLS[@]}"; do
    command -v "$tool" >/dev/null || MISSING+=("$tool")
done
[[ ${#MISSING[@]} -eq 0 ]] || die "missing tools: ${MISSING[*]}"
[[ "$MOUNT" == / ]] || MOUNT=${MOUNT%/}
[[ "$DESTINATION" == / ]] || DESTINATION=${DESTINATION%/}

# ---------------------------------------------------------------------------------------------------------------
section "Prechecks (they change nothing)"
if [[ "$RECIPIENT" =~ $RECIPIENT_PATTERN ]]; then
    ok "the recipient is an age public key"
elif [[ "$RECIPIENT" == AGE-SECRET-KEY-* ]]; then
    # Never echoed back: it is a secret, and it has just been typed on this server.
    problem "--destinatario is a PRIVATE key. It must never be on this server: make a new pair and give the public one"
else
    problem "--destinatario is not an age public key (age1...)"
fi
if [[ "$MOUNT" == / ]]; then
    problem "--montaje is the system disk: the copies must go to another one"
elif [[ "$MOUNT" == /* ]] && mountpoint -q "$MOUNT"; then
    ok "$MOUNT is a mount point"
else
    problem "$MOUNT is not a mount point: the copies would end up on the system disk"
fi
# systemd reads % in a path of a unit as a specifier, and a link on the way could lead out of the mount.
if [[ "$DESTINATION" != "$MOUNT"/* || "$DESTINATION" == *[[:space:]%]* || "$DESTINATION" == *..* ]]; then
    problem "--destino must be a directory inside $MOUNT, without spaces or %"
elif [[ -e "$DESTINATION" && ! -d "$DESTINATION" ]] || [[ "$(realpath -m -- "$DESTINATION")" != "$DESTINATION" ]]; then
    problem "--destino must be a real directory: $DESTINATION is, or goes through, a symbolic link or a file"
else
    ok "the destination is inside $MOUNT"
fi
if id "$DEPLOY_USER" >/dev/null 2>&1 && [[ -d "$CLONE/.git" && -d "$STATE" ]]; then
    ok "the automatic deployment is installed (user $DEPLOY_USER, its clone and its state)"
else
    problem "the automatic deployment is not installed: run instalar-despliegue.sh first"
fi
for script in "${SCRIPTS[@]}"; do
    [[ -f "$CLONE/infra/staging/$script" ]] || problem "the clone does not have infra/staging/$script yet: merge and deploy the commit that adds it"
done
for unit in "${SERVICES[@]}"; do
    [[ -f "$UNIT_SOURCE/$unit.service" && -f "$UNIT_SOURCE/$unit.timer" ]] || problem "the clone does not have the units of $unit yet"
done
if [[ " $(id -nG "$DEPLOY_USER" 2>/dev/null) " == *" docker "* ]]; then
    ok "$DEPLOY_USER is in the group docker"
else
    problem "$DEPLOY_USER is not in the group docker"
fi
if [[ -e "$SIGNALS" ]]; then
    if is "$SIGNALS" 600 "$DEPLOY_USER:$DEPLOY_USER"; then
        ok "$SIGNALS exists (mode 600): it is kept as it is"
    else
        note "$SIGNALS exists with another mode or owner: only those are corrected, never its content"
    fi
fi

if [[ "$PROBLEMS" -gt 0 && "$DRY_RUN" -eq 0 ]]; then
    printf '\n%s problem(s): nothing was changed.\n' "$PROBLEMS"
    exit 1
fi

# ---------------------------------------------------------------------------------------------------------------
section "Settings"
ensure_directory "$CONFIG_DIR" 755 root:root
# The optional settings the administrator added to the file are kept: without them, the next copy would prune
# with the default retention.
OPTIONAL=""
if [[ -f "$CONFIG" && ! -L "$CONFIG" ]]; then
    OPTIONAL=$(grep -E '^DENTASOFT_BACKUP_(KEEP_DAILY|KEEP_WEEKLY|MIN_FREE_MB|MAX_AGE_HOURS|WAIT_SECONDS)=[0-9]+$' "$CONFIG" || true)
    # Anything else of the administrator's would be lost without a word: only its name is shown.
    while IFS= read -r line; do
        [[ "$line" =~ ^(DENTASOFT_BACKUP_[A-Z_]+)= ]] || continue
        name=${BASH_REMATCH[1]}
        case "$name" in
            DENTASOFT_BACKUP_DESTINATION | DENTASOFT_BACKUP_MOUNT | DENTASOFT_BACKUP_RECIPIENT | DENTASOFT_BACKUP_STATE) ;;
            *) grep -q -x -F -e "$line" <<<"$OPTIONAL" || warn "$name in $CONFIG is not NAME=number, or is not a setting of the copies: it is not kept" ;;
        esac
    done <"$CONFIG"
fi
ensure_file "$CONFIG" 644 root:root "# Backups of the Dentasoft test environment (M03-T06). Written by instalar-copias.sh.
# No secret goes here: everyone can read it. The key below is the PUBLIC one.
# Optional, kept when the installer runs again: DENTASOFT_BACKUP_KEEP_DAILY (7), DENTASOFT_BACKUP_KEEP_WEEKLY (4),
# DENTASOFT_BACKUP_MIN_FREE_MB (1024), DENTASOFT_BACKUP_MAX_AGE_HOURS (26), DENTASOFT_BACKUP_WAIT_SECONDS (300).
DENTASOFT_BACKUP_DESTINATION=$DESTINATION
DENTASOFT_BACKUP_MOUNT=$MOUNT
DENTASOFT_BACKUP_RECIPIENT=$RECIPIENT
DENTASOFT_BACKUP_STATE=$STATE${OPTIONAL:+$'\n'$OPTIONAL}" || true
if [[ -e "$SIGNALS" ]]; then
    if ! is "$SIGNALS" 600 "$DEPLOY_USER:$DEPLOY_USER"; then
        change "set $SIGNALS to mode 600 and owner $DEPLOY_USER (its content is not touched)"
        [[ "$DRY_RUN" -eq 1 ]] || { chown "$DEPLOY_USER:$DEPLOY_USER" "$SIGNALS" && chmod 600 "$SIGNALS"; }
    fi
else
    change "create $SIGNALS, empty (mode 600, owner $DEPLOY_USER)"
    [[ "$DRY_RUN" -eq 1 ]] || write_file "$SIGNALS" 600 "$DEPLOY_USER:$DEPLOY_USER" "# Signal URLs of healthchecks.io (M03-T06). They are SECRETS: whoever has one can silence an alert.
# Mode 600. Edit it with: sudoedit $SIGNALS
# One https URL per line, as healthchecks.io shows it (https://hc-ping.com/<uuid>). Empty: no signal is sent.
DENTASOFT_HC_HEARTBEAT_URL=
DENTASOFT_HC_BACKUP_URL=
DENTASOFT_HC_RESTORE_TEST_URL="
fi

section "Directory of the copies"
ensure_directory "$DESTINATION" 750 "$DEPLOY_USER:$DEPLOY_USER"

section "systemd"
for unit in dentasoft-backup dentasoft-restore-test; do
    ensure_directory "$UNIT_DIR/$unit.service.d" 755 root:root
done
# The backup writes its destination; the check only reads it. Both wait for the disk.
if ensure_file "$UNIT_DIR/dentasoft-backup.service.d/destino.conf" 644 root:root "# Written by instalar-copias.sh: the destination of the copies on this server.
[Unit]
RequiresMountsFor=$MOUNT
[Service]
ReadWritePaths=$DESTINATION"; then RELOAD=1; fi
if ensure_file "$UNIT_DIR/dentasoft-restore-test.service.d/destino.conf" 644 root:root "# Written by instalar-copias.sh: the disk of the copies on this server.
[Unit]
RequiresMountsFor=$MOUNT"; then RELOAD=1; fi
TIMERS_CHANGED=()
for unit in "${SERVICES[@]}"; do
    for kind in service timer; do
        file=$unit.$kind
        if cmp -s "$UNIT_SOURCE/$file" "$UNIT_DIR/$file" 2>/dev/null && is "$UNIT_DIR/$file" 644 root:root; then
            ok "$UNIT_DIR/$file"
            continue
        fi
        change "install $UNIT_DIR/$file from the clone"
        RELOAD=1
        [[ "$kind" != timer ]] || TIMERS_CHANGED+=("$file")
        [[ "$DRY_RUN" -eq 1 || ! -f "$UNIT_SOURCE/$file" ]] || install -o root -g root -m 644 "$UNIT_SOURCE/$file" "$UNIT_DIR/$file"
    done
done
if [[ "$RELOAD" -eq 1 && "$DRY_RUN" -eq 0 ]]; then systemctl daemon-reload; fi
for unit in "${SERVICES[@]}"; do
    timer=$unit.timer
    if systemctl is-enabled --quiet "$timer" 2>/dev/null && systemctl is-active --quiet "$timer" 2>/dev/null; then
        if [[ " ${TIMERS_CHANGED[*]:-} " == *" $timer "* ]]; then
            change "restart $timer (its file changed)"
            [[ "$DRY_RUN" -eq 1 ]] || systemctl restart "$timer"
        else
            ok "$timer is enabled and active"
        fi
    else
        change "enable and start $timer"
        [[ "$DRY_RUN" -eq 1 ]] || systemctl enable --quiet --now "$timer"
    fi
done

# ---------------------------------------------------------------------------------------------------------------
echo
if [[ "$DRY_RUN" -eq 1 ]]; then
    echo "Dry run: $CHANGES step(s) would be taken, nothing was changed. $PROBLEMS problem(s), $WARNINGS warning(s)."
    [[ "$PROBLEMS" -eq 0 ]] || exit 1
    exit 0
fi
echo "Done: $CHANGES change(s), $WARNINGS warning(s)."
cat <<EOF

Next, by hand (docs/operaciones/copias-y-monitorizacion.md):
  1. The signal URLs of healthchecks.io:   sudoedit $SIGNALS
  2. A first copy, now:                    sudo systemctl start dentasoft-backup.service
     and how it went:                      journalctl -u dentasoft-backup.service -n 20 --no-pager
  3. The copies and the record:            bash infra/staging/copias.sh estado
  4. The timers:                           systemctl list-timers 'dentasoft-*'
EOF
