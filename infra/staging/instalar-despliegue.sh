#!/usr/bin/env bash
# Installs the automatic deployment of the test environment on the home server (M03-T04, ADR 0023): the user that
# deploys, its clone of the repository, its state, and the systemd timer that looks for a new commit every five
# minutes. Documentation: docs/operaciones/entorno-de-pruebas.md.
#
#   1. Prechecks. They change nothing. If one fails, the run ends listing every problem it found.
#   2. With --dry-run, it then shows every step it would take, and changes nothing.
#   3. Otherwise it takes the steps. Each one looks first at what is already there: a second run changes nothing.
#
# What it leaves on the server:
#   - the system user and group dentasoft-deploy: no login shell, a locked password, in the group docker and never
#     in sudo. The administrator who runs this script joins that group, to see the state and to pause without sudo;
#   - /var/lib/dentasoft-deploy/repo, a clone of main that belongs to that user, and estado/, its state;
#   - the secrets file of the environment, MOVED from the administrator's checkout into that clone (mode 600, owned
#     by the deployment user). The original is removed only after the copy is compared with it, byte by byte;
#   - /etc/dentasoft-deploy/despliegue.env, the two settings the service reads. No secret goes there;
#   - dentasoft-deploy.service and dentasoft-deploy.timer, copied from the clone, and the timer enabled.
#
# The automatic deployment is installed PAUSED: the timer runs, and the poller does nothing until
# `despliegue-automatico.sh reanudar`.
#
# It never prints a value of the secrets file, never touches a container, a volume or the firewall, and never
# edits sudoers. It only asks Docker which images the environment runs, and sudo what it would let the user do.
#
# Test hook: the environment variable DENTASOFT_DEPLOY_CLONE_URL replaces the URL the repository is cloned from
# (probar-instalacion.sh clones a local repository). sudo drops it unless it is written on its own command line,
# and every run that uses it says so.
#
# Usage, on the server, from the administration user, in the checkout of the repository:
#   sudo bash infra/staging/instalar-despliegue.sh --repositorio <owner>/<repo> --dry-run    changes nothing
#   sudo bash infra/staging/instalar-despliegue.sh --repositorio <owner>/<repo>              installs
set -euo pipefail
# The output of id, passwd, stat, sudo and docker is parsed: it must not be translated.
export LC_ALL=C LANG=C
# What this script creates does not depend on the umask of the session. Every file gets its mode by name.
umask 022

# Read here, before any command runs as another user with a clean environment (see "Test hook" above).
readonly CLONE_URL_OVERRIDE=${DENTASOFT_DEPLOY_CLONE_URL:-}

readonly DEPLOY_USER=dentasoft-deploy
readonly DEPLOY_HOME=/var/lib/dentasoft-deploy
readonly CLONE=$DEPLOY_HOME/repo
readonly STATE=$DEPLOY_HOME/estado
readonly ENV_DEST=$CLONE/infra/.env.staging
readonly CONFIG_DIR=/etc/dentasoft-deploy
readonly CONFIG=$CONFIG_DIR/despliegue.env
readonly UNIT_DIR=/etc/systemd/system
readonly UNIT_SOURCE=infra/staging/systemd
readonly SERVICE=dentasoft-deploy.service
readonly TIMER=dentasoft-deploy.timer
readonly POLLER=infra/staging/despliegue-automatico.sh
readonly NOLOGIN=/usr/sbin/nologin
# The Compose project of the test environment, as in desplegar.sh.
readonly PROJECT=dentasoft-staging
readonly REPOSITORY_PATTERN='^[A-Za-z0-9][A-Za-z0-9-]*/[A-Za-z0-9._-]+$'
readonly COMMIT_PATTERN='^[0-9a-f]{40}$'
readonly SYSTEM_PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
# What the poller needs when the timer runs it, and what this script uses to create the user.
readonly REQUIRED_TOOLS=(git curl jq docker flock systemctl runuser useradd usermod)

DRY_RUN=0
REPOSITORY=""
DEPLOYED=""
ENV_ORIGIN=""
ADMIN=""
CLONE_URL=""
SCRATCH=""
CLONE_EXISTS=0
# What to do with the secrets file: move (from the administrator's checkout), keep (it is already in the clone) or
# none (it is nowhere: a problem).
SECRETS_STEP=none
JOINED_GROUP=0
CHANGES=0
PROBLEMS=0
WARNINGS=0

usage() {
    cat <<'EOF'
Usage, on the server, from the administration user, in the checkout of the repository:
  sudo bash infra/staging/instalar-despliegue.sh --repositorio <owner>/<repo> --dry-run
  sudo bash infra/staging/instalar-despliegue.sh --repositorio <owner>/<repo>

  --repositorio <owner>/<repo>  the repository on GitHub whose main is deployed.
  --desplegado <commit>         the commit the environment runs now (40 hexadecimal digits). Default: the tag
                                of the running backend and frontend images, when both are tagged with the same
                                commit. Only used by the first installation.
  --env-origen <path>           the secrets file to move into the clone
                                (default: /home/<administration user>/dentasoft/infra/.env.staging).
  --dry-run                     runs the prechecks and shows every step it would take. Changes nothing.

The automatic deployment is installed paused. A second run changes nothing.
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

# as_user <user> <command…>: the command as that user, with nothing of root's environment. git never asks for
# credentials (the repository is public: a question would mean a wrong name) and reads no settings of the user.
as_user() {
    local user=$1 home
    shift
    home=$(getent passwd "$user" | cut -d: -f6) || return 1
    (cd / && runuser -u "$user" -- env -i "HOME=$home" "PATH=$SYSTEM_PATH" LC_ALL=C LANG=C \
        GIT_TERMINAL_PROMPT=0 GIT_CONFIG_GLOBAL=/dev/null "$@")
}

# in_group <user> <group>
in_group() { [[ " $(id -nG "$1" 2>/dev/null) " == *" $2 "* ]]; }
account_field() { getent passwd "$DEPLOY_USER" | cut -d: -f"$1"; }
password_locked() { [[ "$(passwd -S "$DEPLOY_USER" 2>/dev/null | awk '{print $2}')" == L ]]; }
# sudoers gives the deployment user something, through any of its rules. sudo is only asked.
may_use_sudo() {
    [[ "$(sudo -n -l -U "$DEPLOY_USER" 2>/dev/null || true)" == *"may run the following commands"* ]]
}
# is <path> <mode> <owner:group>
is() { [[ "$(stat -c '%a %U:%G' "$1" 2>/dev/null)" == "$2 $3" ]]; }

# image_commit <service>: the commit in the tag of the image that the service of the environment runs, if any.
image_commit() {
    local id image
    id=$(docker ps -q --filter "label=com.docker.compose.project=$PROJECT" \
        --filter "label=com.docker.compose.service=$1" 2>/dev/null | tail -n 1) || true
    [[ -n "$id" ]] || return 0
    image=$(docker inspect --format '{{.Config.Image}}' "$id" 2>/dev/null) || return 0
    if [[ "$image" =~ :([0-9a-f]{40})(@sha256:[0-9a-f]{64})?$ ]]; then echo "${BASH_REMATCH[1]}"; fi
}

# in_main <commit>: the commit is in the history of main, in the clone or in the copy the prechecks made.
in_main() {
    if [[ "$CLONE_EXISTS" -eq 1 ]]; then
        as_user "$DEPLOY_USER" git -C "$CLONE" merge-base --is-ancestor "$1" origin/main 2>/dev/null
    else
        as_user "$ADMIN" git --git-dir "$SCRATCH/main.git" merge-base --is-ancestor "$1" main 2>/dev/null
    fi
}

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

# shellcheck disable=SC2317,SC2329  # invoked by the trap (older ShellCheck reports it as SC2317)
cleanup() {
    # The copy of main the prechecks made, as the user who made it. The pattern is the one of its mktemp.
    [[ "$SCRATCH" != /tmp/dentasoft-instalar.* ]] || as_user "$ADMIN" rm -rf -- "$SCRATCH" || true
}

while [[ $# -gt 0 ]]; do
    case $1 in
        --repositorio | --desplegado | --env-origen)
            [[ $# -ge 2 ]] || die "$1 needs a value."
            case $1 in
                --repositorio) REPOSITORY=$2 ;;
                --desplegado) DEPLOYED=$2 ;;
                --env-origen) ENV_ORIGIN=$2 ;;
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

# The administrator is whoever ran sudo: that user joins the group, and its checkout holds the secrets file.
ADMIN=${SUDO_USER:-}
if [[ "$EUID" -ne 0 || -z "$ADMIN" || "$(id -u "$ADMIN" 2>/dev/null || echo 0)" -eq 0 ]]; then
    die "run it with sudo from the administration user, not as that user alone and not from a root session:" \
        "sudo bash $0 --repositorio <owner>/<repo> --dry-run"
fi
[[ -n "$REPOSITORY" ]] || die "--repositorio is required: <owner>/<repo>, the repository on GitHub."
[[ "$REPOSITORY" =~ $REPOSITORY_PATTERN ]] ||
    die "--repositorio must be <owner>/<repo>, as in the address of the repository on GitHub, and nothing else."
[[ -z "$DEPLOYED" || "$DEPLOYED" =~ $COMMIT_PATTERN ]] ||
    die "--desplegado must be a commit: its 40 hexadecimal digits, in lowercase."
ENV_ORIGIN=${ENV_ORIGIN:-/home/$ADMIN/dentasoft/infra/.env.staging}
[[ "$ENV_ORIGIN" == /* ]] || die "--env-origen must be an absolute path."
CLONE_URL=${CLONE_URL_OVERRIDE:-https://github.com/$REPOSITORY.git}

MISSING=()
for tool in "${REQUIRED_TOOLS[@]}"; do
    command -v "$tool" >/dev/null || MISSING+=("$tool")
done
[[ ${#MISSING[@]} -eq 0 ]] || die "required and not installed: ${MISSING[*]}."
trap cleanup EXIT

section "Prechecks"
ok "run by $ADMIN through sudo; the required tools are installed"
[[ -z "$CLONE_URL_OVERRIDE" ]] ||
    note "test hook: DENTASOFT_DEPLOY_CLONE_URL is set, so the repository is cloned from $CLONE_URL, not from" \
        "GitHub"
getent group docker >/dev/null || problem "the group docker does not exist: install Docker first."

if getent passwd "$DEPLOY_USER" >/dev/null; then
    BEFORE=$PROBLEMS
    [[ "$(account_field 6)" == "$DEPLOY_HOME" ]] ||
        problem "the user $DEPLOY_USER has the home $(account_field 6), not $DEPLOY_HOME. This script did not" \
            "create it."
    [[ "$(account_field 7)" == "$NOLOGIN" ]] ||
        problem "the user $DEPLOY_USER has the shell $(account_field 7), not $NOLOGIN:" \
            "usermod --shell $NOLOGIN $DEPLOY_USER"
    password_locked ||
        problem "the user $DEPLOY_USER has a password, or its password is not locked: passwd -l $DEPLOY_USER"
    if in_group "$DEPLOY_USER" sudo; then
        problem "the user $DEPLOY_USER is in the group sudo, and it must never be: gpasswd -d $DEPLOY_USER sudo"
    elif may_use_sudo; then
        problem "the user $DEPLOY_USER may use sudo (see: sudo -l -U $DEPLOY_USER), and it must never: remove" \
            "that rule."
    fi
    [[ "$PROBLEMS" -gt "$BEFORE" ]] ||
        ok "the user $DEPLOY_USER exists: no login shell, a locked password and no sudo"
else
    note "the user $DEPLOY_USER does not exist yet"
fi

# The deployed commit is written once, by the first installation. From then on the file belongs to the poller.
if [[ -f "$STATE/desplegado" ]]; then
    RECORDED=$(sed -n 's/^COMMIT=//p' "$STATE/desplegado" | tail -n 1)
    if [[ "$RECORDED" =~ $COMMIT_PATTERN ]]; then
        ok "$STATE/desplegado already records commit $RECORDED: it is not changed"
        [[ -z "$DEPLOYED" || "$DEPLOYED" == "$RECORDED" ]] ||
            warn "--desplegado $DEPLOYED is ignored: only the first installation writes the deployed commit."
    else
        problem "$STATE/desplegado has no line COMMIT=<commit>. Look at it before anything is deployed over it."
    fi
elif [[ -n "$DEPLOYED" ]]; then
    ok "the environment runs commit $DEPLOYED, as --desplegado says"
else
    BACKEND=$(image_commit app)
    FRONTEND=$(image_commit frontend)
    if [[ -z "$BACKEND" || -z "$FRONTEND" ]]; then
        problem "--desplegado is required: the environment is not running with a backend and a frontend image" \
            "tagged with their commit."
    elif [[ "$BACKEND" != "$FRONTEND" ]]; then
        problem "--desplegado is required: the backend and the frontend run images of two commits" \
            "($BACKEND and $FRONTEND)."
    else
        DEPLOYED=$BACKEND
        ok "the environment runs the images of commit $DEPLOYED"
    fi
fi

if [[ -L "$ENV_DEST" ]]; then
    problem "$ENV_DEST is a symbolic link, not the secrets file."
elif [[ -e "$ENV_DEST" ]]; then
    SECRETS_STEP=keep
    if is "$ENV_DEST" 600 "$DEPLOY_USER:$DEPLOY_USER"; then
        ok "the secrets file is already in the clone (mode 600, owner $DEPLOY_USER)"
    else
        warn "$ENV_DEST has mode and owner $(stat -c '%a %U:%G' "$ENV_DEST"), not 600 $DEPLOY_USER:$DEPLOY_USER." \
            "It is left as it is: check who could read it."
    fi
    [[ ! -e "$ENV_ORIGIN" && ! -L "$ENV_ORIGIN" ]] ||
        note "$ENV_ORIGIN exists too. Both files are left alone: the environment uses the one in the clone, so" \
            "compare them and remove the other one yourself."
elif [[ -f "$ENV_ORIGIN" && ! -L "$ENV_ORIGIN" ]]; then
    SECRETS_STEP=move
    ok "the secrets file is $ENV_ORIGIN"
else
    problem "the secrets file does not exist: neither $ENV_ORIGIN (a regular file) nor $ENV_DEST. Create it with" \
        "generar-env.sh, or name it with --env-origen."
fi

if [[ -d "$CLONE/.git" ]]; then
    CLONE_EXISTS=1
    ORIGIN=$(as_user "$DEPLOY_USER" git -C "$CLONE" remote get-url origin 2>/dev/null || true)
    if [[ "$ORIGIN" != "$CLONE_URL" ]]; then
        problem "$CLONE is a clone of '$ORIGIN', not of $CLONE_URL."
    elif [[ ! -f "$CLONE/$POLLER" || ! -f "$CLONE/$UNIT_SOURCE/$SERVICE" ||
        ! -f "$CLONE/$UNIT_SOURCE/$TIMER" ]]; then
        problem "$CLONE does not have $POLLER and its units: its checkout is incomplete, or older than the" \
            "automatic deployment. Check out origin/main there as $DEPLOY_USER. Do not remove the directory if" \
            "it already holds the secrets file."
    else
        ok "$CLONE is a clone of $CLONE_URL"
    fi
elif [[ -e "$CLONE" || -L "$CLONE" ]]; then
    problem "$CLONE exists and is not a clone of the repository. Move it away."
else
    # A copy of main, to look at it before anything is created. As the administrator, in a directory that is
    # removed when this script ends: nothing of the repository is handled as root.
    SCRATCH=$(as_user "$ADMIN" mktemp -d /tmp/dentasoft-instalar.XXXXXX)
    if ! as_user "$ADMIN" git clone --quiet --bare --single-branch --branch main "$CLONE_URL" "$SCRATCH/main.git" \
        >/dev/null 2>&1; then
        problem "cannot clone $CLONE_URL (branch main). Is --repositorio right, is the repository public and is" \
            "there a network?"
    else
        ABSENT=()
        for path in "$POLLER" "$UNIT_SOURCE/$SERVICE" "$UNIT_SOURCE/$TIMER"; do
            as_user "$ADMIN" git --git-dir "$SCRATCH/main.git" cat-file -e "main:$path" 2>/dev/null ||
                ABSENT+=("$path")
        done
        if [[ ${#ABSENT[@]} -gt 0 ]]; then
            problem "main does not contain the automatic deployment yet: install after the merge" \
                "(missing in main: ${ABSENT[*]})."
        else
            ok "main of $CLONE_URL contains the poller and its units"
        fi
    fi
fi
# The poller only deploys a commit that descends from the deployed one. Known here only for a first installation.
if [[ "$PROBLEMS" -eq 0 && ! -f "$STATE/desplegado" ]] && ! in_main "$DEPLOYED"; then
    warn "commit $DEPLOYED is not in the history of main. The automatic deployment only deploys a commit that" \
        "descends from the deployed one: check --desplegado, or deploy a commit of main by hand before 'reanudar'."
fi

if [[ "$PROBLEMS" -gt 0 && "$DRY_RUN" -eq 0 ]]; then
    section "Summary"
    echo "$PROBLEMS problem(s), $WARNINGS warning(s). Nothing was changed."
    exit 1
fi

section "User and groups"
if getent passwd "$DEPLOY_USER" >/dev/null; then
    ok "the user $DEPLOY_USER exists"
else
    change "create the system user and group $DEPLOY_USER (home $DEPLOY_HOME, shell $NOLOGIN, locked password)"
    if [[ "$DRY_RUN" -eq 0 ]]; then
        # Its own group, also when a run that did not finish left the group behind.
        GROUP_OPTION=(--user-group)
        if getent group "$DEPLOY_USER" >/dev/null; then GROUP_OPTION=(--gid "$DEPLOY_USER"); fi
        # No home yet: useradd would fill it with the files of /etc/skel. The next section creates it.
        useradd --system "${GROUP_OPTION[@]}" --home-dir "$DEPLOY_HOME" --no-create-home --shell "$NOLOGIN" \
            "$DEPLOY_USER"
        password_locked || die "useradd did not leave the password of $DEPLOY_USER locked."
    fi
fi
if in_group "$DEPLOY_USER" docker; then
    ok "$DEPLOY_USER is in the group docker"
else
    change "add $DEPLOY_USER to the group docker: it is what lets it deploy, and it is equivalent to root on" \
        "this server"
    [[ "$DRY_RUN" -eq 1 ]] || usermod -aG docker "$DEPLOY_USER"
fi
if in_group "$ADMIN" "$DEPLOY_USER"; then
    ok "$ADMIN is in the group $DEPLOY_USER"
else
    change "add $ADMIN to the group $DEPLOY_USER: the state, the pause and the log without sudo"
    JOINED_GROUP=1
    [[ "$DRY_RUN" -eq 1 ]] || usermod -aG "$DEPLOY_USER" "$ADMIN"
fi
if [[ "$DRY_RUN" -eq 0 ]] && { in_group "$DEPLOY_USER" sudo || may_use_sudo; }; then
    die "the user $DEPLOY_USER may use sudo. Nothing else was done: look at 'sudo -l -U $DEPLOY_USER'."
fi

section "Directories"
ensure_directory "$DEPLOY_HOME" 750 "$DEPLOY_USER:$DEPLOY_USER"
# Setgid: what the administrator writes there (the pause) keeps the group of the deployment user.
ensure_directory "$STATE" 2770 "$DEPLOY_USER:$DEPLOY_USER"
ensure_directory "$CONFIG_DIR" 755 root:root

section "Clone"
if [[ "$CLONE_EXISTS" -eq 1 ]]; then
    ok "$CLONE is there: the poller moves it from now on"
else
    change "clone $CLONE_URL into $CLONE as $DEPLOY_USER, at origin/main with a detached HEAD"
    if [[ "$DRY_RUN" -eq 0 ]]; then
        # With the umask of this script, not the stricter one of the service: Compose mounts files of the clone
        # into containers that read them as other users. Nobody else gets in anyway: the home has mode 750.
        as_user "$DEPLOY_USER" git clone --quiet --no-checkout --single-branch --branch main "$CLONE_URL" "$CLONE"
        as_user "$DEPLOY_USER" git -C "$CLONE" -c advice.detachedHead=false checkout --quiet --detach origin/main
        [[ -f "$CLONE/$POLLER" ]] ||
            die "main does not contain the automatic deployment yet: install after the merge ($POLLER is not" \
                "in $CLONE)."
    fi
fi

section "Secrets file"
case $SECRETS_STEP in
    move)
        change "move $ENV_ORIGIN to $ENV_DEST (mode 600, owner $DEPLOY_USER)"
        if [[ "$DRY_RUN" -eq 0 ]]; then
            install -o "$DEPLOY_USER" -g "$DEPLOY_USER" -m 600 "$ENV_ORIGIN" "$ENV_DEST"
            cmp -s "$ENV_ORIGIN" "$ENV_DEST" ||
                die "the copy in $ENV_DEST is not equal to $ENV_ORIGIN. The original is kept: nothing was removed."
            rm -f -- "$ENV_ORIGIN"
            ok "the copy is equal to the original, and the original is removed"
        fi
        ;;
    keep) ok "$ENV_DEST is left as it is" ;;
    none) note "there is no secrets file to move: see the problem above" ;;
esac

section "Settings"
CONFIG_CONTENT="# Settings of the automatic deployment of the test environment. Written by
# infra/staging/instalar-despliegue.sh and read by $SERVICE. No secret goes here: everyone can read it.
DENTASOFT_DEPLOY_REPOSITORY=$REPOSITORY
DENTASOFT_DEPLOY_STATE=$STATE"
if [[ -f "$CONFIG" && ! -L "$CONFIG" && "$(cat "$CONFIG")" == "$CONFIG_CONTENT" ]] &&
    is "$CONFIG" 644 root:root; then
    ok "$CONFIG names $REPOSITORY and $STATE"
else
    change "write $CONFIG (mode 644, owner root): the repository $REPOSITORY and the state directory $STATE"
    [[ "$DRY_RUN" -eq 1 ]] || write_file "$CONFIG" 644 root:root "$CONFIG_CONTENT"
fi

section "State"
if [[ -f "$STATE/desplegado" ]]; then
    ok "$STATE/desplegado is there: the deployed commit and the pause are the poller's from now on"
elif [[ -z "$DEPLOYED" ]]; then
    note "the deployed commit is not known: see the problem above"
else
    NOW=$(date -u +%Y-%m-%dT%H:%M:%SZ)
    # The pause first: a run that stops between the two files must not leave the timer free to deploy.
    if [[ -e "$STATE/PAUSADO" ]]; then
        ok "$STATE/PAUSADO is there: the automatic deployment is paused"
    else
        change "create $STATE/PAUSADO: the automatic deployment is installed paused"
        [[ "$DRY_RUN" -eq 1 ]] || write_file "$STATE/PAUSADO" 640 "$DEPLOY_USER:$DEPLOY_USER" \
            "installed on $NOW and not activated yet: run '$(basename "$POLLER") reanudar'"
    fi
    change "write $STATE/desplegado with COMMIT=$DEPLOYED"
    [[ "$DRY_RUN" -eq 1 ]] || write_file "$STATE/desplegado" 640 "$DEPLOY_USER:$DEPLOY_USER" \
        "COMMIT=$DEPLOYED"$'\n'"FECHA=$NOW"
fi

section "systemd"
UNITS_CHANGED=0
TIMER_CHANGED=0
for unit in "$SERVICE" "$TIMER"; do
    from=$CLONE/$UNIT_SOURCE/$unit
    target=$UNIT_DIR/$unit
    if [[ -f "$from" && ! -L "$from" ]]; then
        if [[ -f "$target" && ! -L "$target" ]] && cmp -s "$from" "$target" && is "$target" 644 root:root; then
            ok "$target is the one of the clone"
            continue
        fi
    elif [[ "$DRY_RUN" -eq 0 ]]; then
        die "$from is not in the clone, or is not a regular file."
    fi
    change "install $target from the clone (mode 644, owner root)"
    UNITS_CHANGED=1
    [[ "$unit" != "$TIMER" ]] || TIMER_CHANGED=1
    [[ "$DRY_RUN" -eq 1 ]] || install -o root -g root -m 644 "$from" "$target"
done
[[ "$UNITS_CHANGED" -eq 0 || "$DRY_RUN" -eq 1 ]] || systemctl daemon-reload
if ! systemctl is-enabled --quiet "$TIMER" 2>/dev/null || ! systemctl is-active --quiet "$TIMER"; then
    change "enable and start $TIMER: the poller runs at once and every five minutes, and does nothing while paused"
    [[ "$DRY_RUN" -eq 1 ]] || systemctl enable --quiet --now "$TIMER"
elif [[ "$TIMER_CHANGED" -eq 1 ]]; then
    change "restart $TIMER: its unit changed"
    [[ "$DRY_RUN" -eq 1 ]] || systemctl restart "$TIMER"
else
    ok "$TIMER is enabled and active"
fi

section "Summary"
if [[ "$DRY_RUN" -eq 1 ]]; then
    echo "Dry run: $CHANGES change(s) would be made, $WARNINGS warning(s), $PROBLEMS problem(s)." \
        "Nothing was changed."
    [[ "$PROBLEMS" -eq 0 ]] || exit 1
    exit 0
fi
echo "Done: $CHANGES change(s) made, $WARNINGS warning(s)."
echo
echo "Next steps:"
if [[ "$JOINED_GROUP" -eq 1 ]]; then
    echo "  - Log out and in again: $ADMIN is now in the group $DEPLOY_USER, and a session only gets its groups"
    echo "    when it starts."
fi
echo "  - See the state (deployed commit, paused or not):"
echo "      bash $CLONE/$POLLER estado"
if [[ -e "$STATE/PAUSADO" ]]; then
    echo "  - The automatic deployment is paused. To activate it:"
    echo "      bash $CLONE/$POLLER reanudar"
fi
echo "  - What each run of the timer did: journalctl -u $SERVICE"
echo "  - A deployment by hand now runs as the deployment user, which owns the clone and the secrets file:"
echo "      sudo -u $DEPLOY_USER bash $CLONE/infra/staging/desplegar.sh --backend <image> --frontend <image>"
