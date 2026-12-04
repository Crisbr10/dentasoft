#!/usr/bin/env bash
# Tests infra/staging/instalar-despliegue.sh and the two systemd units of the automatic deployment (M03-T04) for
# real, in a disposable Ubuntu 24.04 container with systemd. Nothing outside that container is touched, and it is
# removed at the end.
#
# The container has no Docker daemon and no access to GitHub:
#   - `docker` is a stand-in that answers which images "run", and records every call, so the test can tell that the
#     installer only ever asks;
#   - the repository is a local one, given to the installer with its test hook DENTASOFT_DEPLOY_CLONE_URL. Its main
#     holds the real units and a stand-in for the poller, which writes down what the sandbox of the unit lets it
#     do.
#
# It checks that the installer:
#   - refuses to run without sudo, a wrong --repositorio or --desplegado, an environment whose images do not tell
#     the deployed commit, a main without the automatic deployment, a missing secrets file and an account that has
#     a login shell or may use sudo, changing nothing;
#   - changes nothing with --dry-run;
#   - leaves the user, the groups, the directories, the clone, the settings, the state (paused), the secrets file
#     (moved, mode 600) and the units as the design says, and the timer enabled;
#   - never prints a value of the secrets file, never edits sudoers and never touches a container;
#   - changes nothing on a second run, and never pauses again or overwrites the deployed commit.
# And that the service starts under its sandbox: as its own user, read-only outside its directory, with a private
# /tmp, without /home and without new privileges.
#
# A second container then runs the REAL poller under the installed unit. probar-despliegue.sh tests the poller
# rule by rule, but never under systemd: here the sandbox is the subject. GitHub, the registry, cosign and
# desplegar.sh are the stand-ins of that test, taken from its text so that there is one copy of them. It checks
# that, with the file system read-only outside its directory, a private /tmp, no setuid or setgid bit allowed and
# the umask of the unit, the service deploys a new commit of main (the clone moves, the lock is handed to
# desplegar.sh, the state and the record are written, nothing is left behind) and, when the start fails, goes
# back to the previous version; and that the administrator resumes and reads the state without sudo.
#
# The containers are privileged: systemd needs it. It needs Docker and Internet access (apt).
#
# Usage, from the repository root:
#   bash infra/staging/probar-instalacion.sh
set -euo pipefail
# Git Bash on Windows would turn the container paths (/home/…) of docker commands into Windows paths.
export MSYS_NO_PATHCONV=1

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
readonly IMAGE=dentasoft-instalar-prueba
readonly RUN_ID="instalar-prueba-$$"
readonly ADMIN=operador
readonly WORK=/home/$ADMIN/dentasoft
readonly SCRIPT=$WORK/infra/staging/instalar-despliegue.sh
readonly ENV_ORIGIN=$WORK/infra/.env.staging
readonly REPOSITORY=ejemplo/dentasoft
readonly ORIGIN=/srv/origen.git
readonly ORIGIN_WITHOUT_POLLER=/srv/sin-despliegue.git
readonly REGISTRY=registry.dentasoft.test/ejemplo
readonly DEPLOY_USER=dentasoft-deploy
readonly DEPLOY_HOME=/var/lib/dentasoft-deploy
readonly CLONE=$DEPLOY_HOME/repo
readonly STATE=$DEPLOY_HOME/estado
readonly ENV_DEST=$CLONE/infra/.env.staging
readonly CONFIG=/etc/dentasoft-deploy/despliegue.env
readonly UNIT_DIR=/etc/systemd/system
readonly SERVICE=dentasoft-deploy.service
readonly TIMER=dentasoft-deploy.timer
readonly POLLER=$CLONE/infra/staging/despliegue-automatico.sh
# A commit that is not in the repository of the test.
readonly UNKNOWN_COMMIT=0123456789abcdef0123456789abcdef01234567
readonly DIGEST=sha256:89abcdef0123456789abcdef0123456789abcdef0123456789abcdef01234567
# For the second container. The stand-ins of probar-despliegue.sh keep their data in $FAKE: the service has no such
# variable, so they get this path, which the sandbox lets the service write to. The image of cosign is the one
# pinned in the imagenes.env of the test, and the identity is the one the poller derives from $REPOSITORY.
readonly FAKE=$DEPLOY_HOME/simulacion
readonly COSIGN_IMAGE=registry.dentasoft.test/cosign:v0.0.0@$DIGEST
readonly IDENTITY=https://github.com/$REPOSITORY/.github/workflows/ci.yml@refs/heads/main
readonly ISSUER=https://token.actions.githubusercontent.com
readonly LOCK=$CLONE/infra/.env.staging.lock

PASSED=0
OUTPUT=""
CODE=0
# The container the helpers below act on: start_server names it.
SERVER=""
CLONE_URL=$ORIGIN
SECRETS=""
FIRST_COMMIT=""
MAIN_COMMIT=""

cleanup() {
    docker rm -f -v "$RUN_ID-instalador" "$RUN_ID-sondeo" >/dev/null 2>&1 || true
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
        echo "  last output:" >&2
        printf '%s\n' "$OUTPUT" | sed 's/^/    | /' >&2
    fi
    exit 1
}
# run <command…>: keeps the output (both streams) in OUTPUT and the exit status in CODE.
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
    [[ "$CODE" -ne 0 ]] || fail "$1: the script accepted it"
    [[ "$OUTPUT" == *"$2"* ]] || fail "$1: the output does not say '$2'"
    pass "refused: $1"
}
expect_output() {
    [[ "$OUTPUT" == *"$2"* ]] || fail "$1: the output does not say '$2'"
    pass "$1"
}
# same <what> <actual> <expected>
same() {
    [[ "$2" == "$3" ]] || fail "$1: got '$2', expected '$3'"
    pass "$1"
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

# As root inside the container. server_script reads the commands from standard input.
server() { docker exec "$SERVER" "$@"; }
server_script() { docker exec -i "$SERVER" bash -euo pipefail -s; }
# put <file of this machine> <path in the container>
put() { docker exec -i "$SERVER" tee "$2" <"$1" >/dev/null; }

# The fake secrets of the test never appear in what the installer prints. Its output is dropped before failing:
# showing it would repeat the value.
no_secret_in_output() {
    local secret
    while read -r secret; do
        [[ -n "$secret" && "$OUTPUT" == *"$secret"* ]] || continue
        OUTPUT=""
        fail "the installer printed a value of the secrets file"
    done <<<"$SECRETS"
}

# instalar <options…>: the installer as the administrator, through sudo, cloning from the repository of the test.
# The variable is given on sudo's command line, as an administrator would have to: sudo drops it from the
# environment otherwise.
instalar() {
    run server runuser -u "$ADMIN" -- sudo "DENTASOFT_DEPLOY_CLONE_URL=$CLONE_URL" bash "$SCRIPT" "$@"
    no_secret_in_output
}

# running_images <backend image> <frontend image>: what the stand-in for Docker says the environment runs. Without
# arguments, nothing runs.
running_images() {
    server rm -f /srv/docker/app /srv/docker/frontend
    [[ $# -eq 0 ]] || server bash -c "echo '$1' >/srv/docker/app; echo '$2' >/srv/docker/frontend"
}

# snapshot <name>: everything the installer may change, kept as text in the container: /etc (users, groups,
# sudoers, units), the directory of the deployment user, the administrator's checkout and the state of the timer.
snapshot() {
    server bash -c "{
        find /etc $DEPLOY_HOME $WORK -xdev -printf '%p %y %m %u:%g %l\n'
        find /etc $DEPLOY_HOME $WORK -xdev -type f -exec sha256sum {} +
        passwd -S $DEPLOY_USER
        echo enabled=\$(systemctl is-enabled $TIMER)
        echo active=\$(systemctl is-active $TIMER)
    } 2>&1 | sort >/srv/instantaneas/$1"
}
# same_snapshot <what> <name> <name>
same_snapshot() {
    run server diff "/srv/instantaneas/$2" "/srv/instantaneas/$3"
    [[ "$CODE" -eq 0 ]] || fail "$1 (differences between the snapshots $2 and $3 above)"
    pass "$1"
}

# is <path> <mode> <owner:group>
is() { [[ "$(server stat -c '%a %U:%G' "$1")" == "$2 $3" ]]; }
# in_group <user> <group>
in_group() { [[ " $(server id -nG "$1") " == *" $2 "* ]]; }
# The poller's stand-in writes one line per fact it observed from inside the service.
probe_says() { server grep -Fxq -e "$1" "$STATE/sonda"; }
checksum() { server sha256sum "$1" | cut -d ' ' -f 1; }
as_deploy_user() { server runuser -u "$DEPLOY_USER" -- "$@"; }

# start_server <name>: a new container with systemd, as the server is before the installation: the administrator
# with sudo, the group docker, the installer and the secrets file in the administrator's checkout, and the units
# in /srv/unidades, for the repository each part of the test builds.
start_server() {
    local state=""
    SERVER=$1
    docker run -d --name "$SERVER" --privileged --tmpfs /run --tmpfs /run/lock "$IMAGE" >/dev/null
    for _ in $(seq 1 30); do
        state=$(server systemctl is-system-running 2>/dev/null || true)
        if [[ "$state" == running || "$state" == degraded ]]; then break; fi
        sleep 2
    done
    [[ "$state" == running || "$state" == degraded ]] || fail "systemd did not start in the container ($state)"
    server_script <<EOF
useradd -m -s /bin/bash -G sudo $ADMIN
echo '$ADMIN ALL=(ALL) NOPASSWD:ALL' >/etc/sudoers.d/$ADMIN
groupadd docker
install -d -m 0755 /srv/unidades
# The repositories of the test belong to root, and the installer and the poller read them as other users.
git config --system --add safe.directory '*'
install -d -o $ADMIN -g $ADMIN $WORK $WORK/infra $WORK/infra/staging
# A secrets file like the one of the environment, with random values made here: none is in the repository.
umask 077
for name in POSTGRES_PASSWORD DENTASOFT_REDIS_PASSWORD KC_BOOTSTRAP_ADMIN_PASSWORD; do
    echo "\$name=\$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')"
done >$ENV_ORIGIN
chown $ADMIN:$ADMIN $ENV_ORIGIN
EOF
    put "$HERE/instalar-despliegue.sh" "$SCRIPT"
    put "$HERE/systemd/$SERVICE" "/srv/unidades/$SERVICE"
    put "$HERE/systemd/$TIMER" "/srv/unidades/$TIMER"
    SECRETS+=$'\n'$(server sed -n 's/^[A-Z_]*=//p' "$ENV_ORIGIN")
    echo "  $SERVER: systemd is $state"
}

step "Container"
# The base image is the tag, not a digest: it must be the Ubuntu of the server, the image is only used by this
# test, and a digest would only go stale.
docker build -q -t "$IMAGE" - >/dev/null <<'EOF'
FROM ubuntu:24.04
RUN apt-get update \
    && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
        systemd systemd-sysv dbus sudo git curl jq ca-certificates \
    && rm -rf /var/lib/apt/lists/*
CMD ["/sbin/init"]
EOF
start_server "$RUN_ID-instalador"
[[ "$(grep -c . <<<"$SECRETS")" -eq 3 ]] || fail "the secrets file of the test does not have its three values"

server_script <<EOF
install -d -m 0755 /srv/docker /srv/instantaneas
# What the sandbox must hide or protect: a directory anyone may write to, and a file in the server's /tmp.
install -d -m 1777 /srv/escribible
touch /tmp/marca-del-servidor
EOF

# The stand-in for the Docker client: `ps` and `inspect` answer from two files, and anything else fails.
docker exec -i "$SERVER" tee /usr/local/bin/docker >/dev/null <<'EOF'
#!/usr/bin/env bash
echo "$*" >>/srv/docker/llamadas
case ${1:-} in
    ps)
        for argument in "$@"; do
            [[ "$argument" != label=com.docker.compose.service=* ]] || service=${argument##*=}
        done
        [[ ! -f "/srv/docker/${service:-}" ]] || echo "$service"
        ;;
    inspect) cat "/srv/docker/${*: -1}" ;;
    *) exit 1 ;;
esac
EOF

# The stand-in for the poller: the first time the service runs it, it writes down what it can see and do.
docker exec -i "$SERVER" tee /srv/despliegue-automatico.sh >/dev/null <<'EOF'
#!/usr/bin/env bash
# Stand-in for the poller in the test of the installer (infra/staging/probar-instalacion.sh).
set -u
probe=$DENTASOFT_DEPLOY_STATE/sonda
can_write() { touch "$1/sonda-de-escritura" 2>/dev/null && rm -f "$1/sonda-de-escritura" && echo yes || echo no; }
if [[ ! -e "$probe" ]]; then
    {
        echo "arguments=$*"
        echo "user=$(id -un):$(id -gn)"
        echo "in_docker=$([[ " $(id -nG) " == *" docker "* ]] && echo yes || echo no)"
        echo "repository=$DENTASOFT_DEPLOY_REPOSITORY"
        echo "home=$HOME"
        echo "directory=$PWD"
        echo "umask=$(umask)"
        echo "no_new_privileges=$(sed -n 's/^NoNewPrivs:[[:space:]]*//p' /proc/self/status)"
        echo "writes_its_directory=$(can_write /var/lib/dentasoft-deploy)"
        echo "writes_elsewhere=$(can_write /srv/escribible)"
        echo "sees_home_directories=$(ls /home >/dev/null 2>&1 && echo yes || echo no)"
        echo "sees_the_tmp_of_the_server=$([[ -e /tmp/marca-del-servidor ]] && echo yes || echo no)"
    } >"$probe"
fi
echo "paused: stand-in for the poller"
EOF

# main has two commits: the first one is from before the automatic deployment, the second one adds it.
server_script <<EOF
chmod 0755 /usr/local/bin/docker
commit() { git -C /srv/trabajo -c user.name=prueba -c user.email=prueba@dentasoft.test commit -q -m "\$1"; }
git init -q -b main /srv/trabajo
mkdir -p /srv/trabajo/infra/staging/systemd
printf '.env\n.env.*\n' >/srv/trabajo/.gitignore
echo 'services: {}' >/srv/trabajo/infra/compose.yml
git -C /srv/trabajo add -A
commit 'chore: before the automatic deployment'
git clone -q --bare /srv/trabajo $ORIGIN_WITHOUT_POLLER
cp /srv/unidades/$SERVICE /srv/unidades/$TIMER /srv/trabajo/infra/staging/systemd/
cp /srv/despliegue-automatico.sh /srv/trabajo/infra/staging/
git -C /srv/trabajo add -A
commit 'feat: automatic deployment'
git clone -q --bare /srv/trabajo $ORIGIN
EOF
FIRST_COMMIT=$(server git -C /srv/trabajo rev-parse HEAD~1)
MAIN_COMMIT=$(server git -C /srv/trabajo rev-parse HEAD)
SECRETS_CHECKSUM=$(checksum "$ENV_ORIGIN")
readonly FIRST_COMMIT MAIN_COMMIT SECRETS_CHECKSUM
echo "  main is at $MAIN_COMMIT"

step "Before: nothing is installed"
# One run through sudo before the first snapshot: sudo leaves a file in the administrator's home the first time.
check "the administrator can use sudo" server runuser -u "$ADMIN" -- sudo true
check_not "the deployment user does not exist" server getent passwd "$DEPLOY_USER"
snapshot antes

step "The installer refuses what it must, and changes nothing"
run server runuser -u "$ADMIN" -- bash "$SCRIPT" --help
expect_ok "--help needs no sudo"
expect_output "it shows the options" "--repositorio <owner>/<repo>"
run server runuser -u "$ADMIN" -- bash "$SCRIPT" --repositorio "$REPOSITORY" --desplegado "$FIRST_COMMIT"
expect_refused "the administrator without sudo" "run it with sudo from the administration user"
run server bash "$SCRIPT" --repositorio "$REPOSITORY" --desplegado "$FIRST_COMMIT"
expect_refused "root without sudo" "run it with sudo from the administration user"
run server sudo bash "$SCRIPT" --repositorio "$REPOSITORY" --desplegado "$FIRST_COMMIT"
expect_refused "sudo from a root session" "run it with sudo from the administration user"
instalar --desplegado "$FIRST_COMMIT"
expect_refused "no repository" "--repositorio is required"
for repository in ejemplo ejemplo/dentasoft/otro -ejemplo/dentasoft "ejemplo/denta soft" \
    https://github.test/ejemplo/dentasoft "ejemplo/dentasoft;id"; do
    instalar --repositorio "$repository" --desplegado "$FIRST_COMMIT"
    expect_refused "the repository '$repository'" "--repositorio must be <owner>/<repo>"
done
for commit in abc123 "${FIRST_COMMIT^^}" "${FIRST_COMMIT}0" main; do
    instalar --repositorio "$REPOSITORY" --desplegado "$commit"
    expect_refused "the deployed commit '$commit'" "--desplegado must be a commit"
done
instalar --repositorio "$REPOSITORY" --desplegado "$FIRST_COMMIT" --env-origen infra/.env.staging
expect_refused "a relative path for the secrets file" "--env-origen must be an absolute path"
instalar --repositorio "$REPOSITORY" --desplegado "$FIRST_COMMIT" --sin-pausa
expect_refused "an unknown option" "unknown option: --sin-pausa"
server mv /usr/bin/jq /usr/bin/jq.apartado
instalar --repositorio "$REPOSITORY" --desplegado "$FIRST_COMMIT"
expect_refused "a server without a tool the poller needs" "required and not installed: jq."
server mv /usr/bin/jq.apartado /usr/bin/jq

# Without --desplegado, the commit is the tag of the two images the environment runs.
instalar --repositorio "$REPOSITORY"
expect_refused "no deployed commit, and nothing running" "--desplegado is required: the environment is not running"
running_images "$REGISTRY/dentasoft-backend:$FIRST_COMMIT" "$REGISTRY/dentasoft-frontend:$MAIN_COMMIT"
instalar --repositorio "$REPOSITORY"
expect_refused "images of two different commits" "--desplegado is required: the backend and the frontend run"
running_images "$REGISTRY/dentasoft-backend:latest" "$REGISTRY/dentasoft-frontend:latest"
instalar --repositorio "$REPOSITORY"
expect_refused "images that are not tagged with a commit" \
    "--desplegado is required: the environment is not running"
running_images "$REGISTRY/dentasoft-backend:$FIRST_COMMIT" "$REGISTRY/dentasoft-frontend:$FIRST_COMMIT@$DIGEST"
instalar --repositorio "$REPOSITORY" --dry-run
expect_ok "images of one commit: --desplegado is not needed"
expect_output "the commit is the tag of the running images" \
    "the environment runs the images of commit $FIRST_COMMIT"
running_images

CLONE_URL=$ORIGIN_WITHOUT_POLLER
instalar --repositorio "$REPOSITORY" --desplegado "$FIRST_COMMIT"
expect_refused "a main without the automatic deployment" \
    "main does not contain the automatic deployment yet: install after the merge"
CLONE_URL=/srv/no-existe.git
instalar --repositorio "$REPOSITORY" --desplegado "$FIRST_COMMIT"
expect_refused "a repository that cannot be cloned" "cannot clone /srv/no-existe.git"
CLONE_URL=$ORIGIN
instalar --repositorio "$REPOSITORY" --desplegado "$FIRST_COMMIT" --env-origen "/home/$ADMIN/no-existe"
expect_refused "no secrets file" "the secrets file does not exist"
snapshot rechazos
same_snapshot "none of the refused runs changed anything" antes rechazos

step "An account that is not the one of the design is refused"
server useradd --system --user-group --home-dir "$DEPLOY_HOME" --no-create-home --shell /usr/sbin/nologin \
    --groups sudo "$DEPLOY_USER"
instalar --repositorio "$REPOSITORY" --desplegado "$FIRST_COMMIT"
expect_refused "a deployment user in the group sudo" "is in the group sudo"
server gpasswd -d "$DEPLOY_USER" sudo >/dev/null
server bash -c "echo '$DEPLOY_USER ALL=(root) NOPASSWD: /usr/bin/true' >/etc/sudoers.d/prueba"
instalar --repositorio "$REPOSITORY" --desplegado "$FIRST_COMMIT"
expect_refused "a deployment user that sudoers lets run a command" "may use sudo"
server rm /etc/sudoers.d/prueba
server usermod --shell /bin/bash "$DEPLOY_USER"
instalar --repositorio "$REPOSITORY" --desplegado "$FIRST_COMMIT"
expect_refused "a deployment user with a login shell" "has the shell /bin/bash"
server usermod --shell /usr/sbin/nologin "$DEPLOY_USER"
server bash -c "echo '$DEPLOY_USER:clave-de-prueba-no-es-real' | chpasswd"
instalar --repositorio "$REPOSITORY" --desplegado "$FIRST_COMMIT"
expect_refused "a deployment user with a password" "password is not locked"
check_not "the refused runs did not get as far as the clone" server test -e "$DEPLOY_HOME"
server userdel "$DEPLOY_USER"
check_not "the account of the test is removed again" server getent passwd "$DEPLOY_USER"

step "--dry-run changes nothing"
snapshot antes-del-ensayo
SUDOERS_BEFORE=$(server bash -c 'cat /etc/sudoers /etc/sudoers.d/* | sha256sum')
instalar --repositorio "$REPOSITORY" --desplegado "$FIRST_COMMIT" --dry-run
expect_ok "the dry run succeeds"
expect_output "it announces the user" "would    create the system user and group $DEPLOY_USER"
expect_output "it announces the group docker" "would    add $DEPLOY_USER to the group docker"
expect_output "it announces the administrator's group" "would    add $ADMIN to the group $DEPLOY_USER"
expect_output "it announces the state directory" "would    create $STATE (mode 2770"
expect_output "it announces the clone" "would    clone $ORIGIN into $CLONE"
expect_output "it announces the move of the secrets file" "would    move $ENV_ORIGIN to $ENV_DEST"
expect_output "it announces the settings" "would    write $CONFIG"
expect_output "it announces the deployed commit" "would    write $STATE/desplegado with COMMIT=$FIRST_COMMIT"
expect_output "it announces the pause" "would    create $STATE/PAUSADO"
expect_output "it announces the units" "would    install $UNIT_DIR/$SERVICE"
expect_output "it announces the timer" "would    enable and start $TIMER"
expect_output "it says that the clone URL is the one of the test" "test hook"
expect_output "it says nothing was changed" "Nothing was changed."
[[ "$OUTPUT" != *"warning  "* ]] || fail "the dry run warns about a commit that is in the history of main"
pass "it does not warn about a deployed commit that is in the history of main"
snapshot despues-del-ensayo
same_snapshot "nothing changed: no user, no file, and the secrets file where it was" \
    antes-del-ensayo despues-del-ensayo
check_not "the deployment user still does not exist" server getent passwd "$DEPLOY_USER"
check_not "no scratch directory is left" server bash -c 'ls -d /tmp/dentasoft-instalar.*'
instalar --repositorio "$REPOSITORY" --desplegado "$UNKNOWN_COMMIT" --dry-run
expect_ok "a deployed commit that main does not have is accepted"
expect_output "with a warning" "warning  commit $UNKNOWN_COMMIT is not in the history of main"
CLONE_URL=$ORIGIN_WITHOUT_POLLER
instalar --repositorio "$REPOSITORY" --desplegado "$FIRST_COMMIT" --dry-run
expect_refused "a dry run that finds a problem" "main does not contain the automatic deployment yet"
expect_output "it still shows the steps" "would    create the system user and group $DEPLOY_USER"
expect_output "it counts the problem" "1 problem(s). Nothing was changed."
CLONE_URL=$ORIGIN
snapshot despues-de-los-ensayos
same_snapshot "none of the dry runs changed anything" antes-del-ensayo despues-de-los-ensayos

step "A real run installs the automatic deployment"
server bash -c ': >/srv/docker/llamadas'
instalar --repositorio "$REPOSITORY" --desplegado "$FIRST_COMMIT"
expect_ok "the run succeeds"
INSTALL_OUTPUT=$OUTPUT
check "the user has its home and no login shell" server bash -c \
    "[[ \$(getent passwd $DEPLOY_USER | cut -d: -f6-7) == $DEPLOY_HOME:/usr/sbin/nologin ]]"
check "it is a system user" server bash -c "[[ \$(id -u $DEPLOY_USER) -lt 1000 ]]"
check "its password is locked" server bash -c "[[ \$(passwd -S $DEPLOY_USER | cut -d ' ' -f 2) == L ]]"
check "it is in the group docker" in_group "$DEPLOY_USER" docker
check_not "it is not in the group sudo" in_group "$DEPLOY_USER" sudo
check "sudo has nothing for it" server bash -c "sudo -l -U $DEPLOY_USER | grep -Fq 'is not allowed to run sudo'"
check "the administrator is in its group" in_group "$ADMIN" "$DEPLOY_USER"
[[ "$(server bash -c 'cat /etc/sudoers /etc/sudoers.d/* | sha256sum')" == "$SUDOERS_BEFORE" ]] ||
    fail "the installer changed sudoers"
pass "sudoers is as it was"
check "the home has mode 750" is "$DEPLOY_HOME" 750 "$DEPLOY_USER:$DEPLOY_USER"
check "the state directory has mode 2770" is "$STATE" 2770 "$DEPLOY_USER:$DEPLOY_USER"
check "the clone belongs to the deployment user" is "$CLONE" 755 "$DEPLOY_USER:$DEPLOY_USER"
check "the clone comes from the repository" server bash -c \
    "[[ \$(runuser -u $DEPLOY_USER -- git -C $CLONE remote get-url origin) == $ORIGIN ]]"
check "the clone is at main" server bash -c \
    "[[ \$(runuser -u $DEPLOY_USER -- git -C $CLONE rev-parse HEAD) == $MAIN_COMMIT ]]"
check_not "its HEAD is detached" as_deploy_user git -C "$CLONE" symbolic-ref -q HEAD
check "it has no local changes" server bash -c \
    "[[ -z \$(runuser -u $DEPLOY_USER -- git -C $CLONE status --porcelain) ]]"
check "the secrets file is in the clone, mode 600" is "$ENV_DEST" 600 "$DEPLOY_USER:$DEPLOY_USER"
[[ "$(checksum "$ENV_DEST")" == "$SECRETS_CHECKSUM" ]] || fail "the secrets file is not the same after the move"
pass "it has the content of the original"
check_not "the original is gone" server test -e "$ENV_ORIGIN"
check "the settings directory belongs to root" is /etc/dentasoft-deploy 755 root:root
check "the settings file belongs to root, mode 644" is "$CONFIG" 644 root:root
check "it names the repository" server grep -Fxq "DENTASOFT_DEPLOY_REPOSITORY=$REPOSITORY" "$CONFIG"
check "it names the state directory" server grep -Fxq "DENTASOFT_DEPLOY_STATE=$STATE" "$CONFIG"
check "it sets nothing else" server bash -c "[[ \$(grep -c -v '^#' $CONFIG) -eq 2 ]]"
check "the deployed commit is recorded" server grep -Fxq "COMMIT=$FIRST_COMMIT" "$STATE/desplegado"
check "with its date in UTC" \
    server grep -Exq 'FECHA=[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z' "$STATE/desplegado"
check "the group can read it, and nobody else" is "$STATE/desplegado" 640 "$DEPLOY_USER:$DEPLOY_USER"
check "the automatic deployment is paused" server test -s "$STATE/PAUSADO"
check "the reason is one line" server bash -c "[[ \$(wc -l <$STATE/PAUSADO) -eq 1 ]]"
for unit in "$SERVICE" "$TIMER"; do
    check "$unit is installed, root's and mode 644" is "$UNIT_DIR/$unit" 644 root:root
    check "$unit is the one of the repository" server cmp "$UNIT_DIR/$unit" "/srv/unidades/$unit"
    run server systemd-analyze verify "$UNIT_DIR/$unit"
    [[ "$CODE" -eq 0 && -z "$OUTPUT" ]] || fail "systemd-analyze verify $unit: exit status $CODE"
    pass "systemd-analyze verify has nothing to say about $unit"
done
check "the timer is enabled" server systemctl is-enabled --quiet "$TIMER"
check "the timer is active" server systemctl is-active --quiet "$TIMER"
OUTPUT=$INSTALL_OUTPUT
expect_output "the summary counts the changes" "change(s) made, 0 warning(s)."
expect_output "it tells the administrator to log in again" "Log out and in again"
expect_output "it tells how to see the state" "bash $POLLER estado"
expect_output "it tells how to activate it" "bash $POLLER reanudar"
expect_output "it tells how to deploy by hand from now on" \
    "sudo -u $DEPLOY_USER bash $CLONE/infra/staging/desplegar.sh"
run server cat /srv/docker/llamadas
[[ -z "$(grep -v -E -e '^(ps -q|inspect) ' <<<"$OUTPUT" || true)" ]] ||
    fail "the installer did more with Docker than ask"
pass "Docker was not asked to do anything"

step "The service runs the poller under its sandbox"
run server systemctl start "$SERVICE"
expect_ok "the service starts and ends without error"
check "its result is success" server bash -c "[[ \$(systemctl show -p Result --value $SERVICE) == success ]]"
run server cat "$STATE/sonda"
check "it ran the poller with 'comprobar'" probe_says "arguments=comprobar"
check "as the deployment user" probe_says "user=$DEPLOY_USER:$DEPLOY_USER"
check "in the group docker" probe_says "in_docker=yes"
check "with the repository of the settings file" probe_says "repository=$REPOSITORY"
check "with its home" probe_says "home=$DEPLOY_HOME"
check "from its directory" probe_says "directory=$DEPLOY_HOME"
check "with umask 0027" probe_says "umask=0027"
check "it cannot gain privileges" probe_says "no_new_privileges=1"
check "it can write in its directory" probe_says "writes_its_directory=yes"
check "it cannot write anywhere else" probe_says "writes_elsewhere=no"
check "it does not see the home directories" probe_says "sees_home_directories=no"
check "its /tmp is not the server's" probe_says "sees_the_tmp_of_the_server=no"
# A new session of the administrator has the group: no sudo is needed to read the state or to run the poller.
check "the administrator can read the state through the group" \
    server runuser -u "$ADMIN" -- cat "$STATE/desplegado"
check "the administrator can run the poller through the group" server runuser -u "$ADMIN" -- \
    env "DENTASOFT_DEPLOY_STATE=$STATE" "DENTASOFT_DEPLOY_REPOSITORY=$REPOSITORY" bash "$POLLER" estado
OUTPUT=""

step "A second run changes nothing"
# As `reanudar` would: a later run must not pause again.
server rm "$STATE/PAUSADO"
snapshot instalado
instalar --repositorio "$REPOSITORY" --desplegado "$UNKNOWN_COMMIT"
expect_ok "the run succeeds"
expect_output "it made no change" "Done: 0 change(s) made"
expect_output "it says that the deployed commit is not changed" "already records commit $FIRST_COMMIT"
expect_output "and that --desplegado is ignored" "warning  --desplegado $UNKNOWN_COMMIT is ignored"
snapshot segunda
same_snapshot "nothing changed: the deployed commit is kept and the pause does not come back" instalado segunda
instalar --repositorio "$REPOSITORY"
expect_ok "once installed, the deployed commit is not asked for"
expect_output "it made no change" "Done: 0 change(s) made, 0 warning(s)."
instalar --repositorio "$REPOSITORY" --dry-run
expect_ok "the dry run succeeds"
expect_output "it has nothing to change" "Dry run: 0 change(s) would be made"
snapshot tercera
same_snapshot "nothing changed" instalado tercera

step "A secrets file left in the administrator's checkout is not touched"
server bash -c "umask 077
    echo 'POSTGRES_PASSWORD=otro-valor-de-prueba' >$ENV_ORIGIN
    chown $ADMIN:$ADMIN $ENV_ORIGIN"
SECRETS+=$'\n'otro-valor-de-prueba
snapshot dos-ficheros
instalar --repositorio "$REPOSITORY"
expect_ok "the run succeeds"
expect_output "it says that both files are left alone" "Both files are left alone"
snapshot dos-ficheros-despues
same_snapshot "neither file changed" dos-ficheros dos-ficheros-despues
server rm "$ENV_ORIGIN"

step "A unit that is not the one of the clone is installed again"
server bash -c "echo '# changed by hand' >>$UNIT_DIR/$TIMER"
instalar --repositorio "$REPOSITORY"
expect_ok "the run succeeds"
expect_output "it installs the unit" "change   install $UNIT_DIR/$TIMER"
expect_output "it restarts the timer" "change   restart $TIMER"
check "the unit is the one of the repository again" server cmp "$UNIT_DIR/$TIMER" "/srv/unidades/$TIMER"
check "the timer is active" server systemctl is-active --quiet "$TIMER"
check_not "the pause did not come back" server test -e "$STATE/PAUSADO"

step "A repository other than the one of the clone is refused"
snapshot antes-de-otro-repositorio
CLONE_URL=$ORIGIN_WITHOUT_POLLER
instalar --repositorio ejemplo/otro
expect_refused "a clone of another repository" "is a clone of '$ORIGIN', not of $ORIGIN_WITHOUT_POLLER"
snapshot despues-de-otro-repositorio
same_snapshot "the refused run changed nothing" antes-de-otro-repositorio despues-de-otro-repositorio

# ---------------------------------------------------------------------------------------------------------------
# Second container: the real poller under the installed unit.
# ---------------------------------------------------------------------------------------------------------------

# stand_in <text that opens its here-document>: one of the scripts probar-despliegue.sh writes for the poller (the
# simulated curl and docker, and the stub of desplegar.sh), as it is in that file.
stand_in() {
    awk -v start="$1" 'found && $0 == "EOF" { exit } found { print } index($0, start) { found = 1 }' \
        "$HERE/probar-despliegue.sh"
}
# install_stand_in <text that opens its here-document> <path in the container>: with $FAKE set in its second line,
# because nothing sets it in the environment of the service.
install_stand_in() {
    local text
    text=$(stand_in "$1")
    # shellcheck disable=SC2016  # the name of the variable, as the stand-ins write it
    [[ "$text" == '#!/usr/bin/env bash'* && "$text" == *'$FAKE/'* ]] ||
        fail "probar-despliegue.sh no longer writes a stand-in with: $1"
    sed "1a FAKE=$FAKE" <<<"$text" | docker exec -i "$SERVER" tee "$2" >/dev/null
    server chmod 0755 "$2"
}
# simulate <helper of probar-despliegue.sh> <arguments…>: green <commit>, image_ref <backend|frontend> <commit>
# shellcheck disable=SC2016  # "$@" is for the shell of the container
simulate() { server bash -c '. /srv/simulacion.sh; "$@"' _ "$@"; }
# new_commit <label>: adds a commit to main of the origin, with a file of its own, and prints its hash.
new_commit() {
    server_script <<EOF
echo '$1' >/srv/trabajo/cambio.txt
git -C /srv/trabajo add -A
git -C /srv/trabajo -c user.name=prueba -c user.email=prueba@dentasoft.test commit -q -m '$1'
git -C /srv/trabajo push -q $ORIGIN main
git -C /srv/trabajo rev-parse HEAD
EOF
}
# start_service: starts the service and waits for it. CODE is the exit status of systemctl, and OUTPUT what this
# run of the poller wrote to the journal, which is what a failed check shows.
start_service() {
    local since code
    since=$(server date '+%Y-%m-%d %H:%M:%S')
    run server systemctl start "$SERVICE"
    code=$CODE
    server journalctl --sync
    run server journalctl --unit "$SERVICE" --since "$since" --no-pager --output cat
    CODE=$code
    no_secret_in_output
}
# service_ended <Result> <ExecMainStatus>: how systemd says the last run ended.
service_ended() {
    [[ "$(server systemctl show --property Result,ExecMainStatus "$SERVICE" | sort | tr '\n' ' ')" == \
        "ExecMainStatus=$2 Result=$1 " ]]
}
state_says() { server grep -Fxq -e "$1" "$STATE/desplegado"; }
recorded() { server grep -Eq -e "^[0-9TZ:-]+ commit=$1 resultado=$2 " "$STATE/despliegues.log"; }
clone_head() { as_deploy_user git -C "$CLONE" rev-parse HEAD; }
deployments() { server cat "$FAKE/desplegar.calls"; }
no_scratch_left() { [[ -z "$(server find "$STATE" -maxdepth 1 -name 'tmp.*')" ]]; }

step "Second container: the real poller, installed"
docker rm -f -v "$SERVER" >/dev/null
start_server "$RUN_ID-sondeo"
# shellcheck disable=SC2016  # the texts below are the ones of probar-despliegue.sh, not expansions of this script
{
    install_stand_in 'cat >"$FAKE/bin/curl" <<' /usr/local/bin/curl
    install_stand_in 'cat >"$FAKE/bin/docker" <<' /usr/local/bin/docker
    install_stand_in 'cat >"$ORIGIN/infra/staging/desplegar.sh" <<' /srv/desplegar.sh
}
put "$HERE/despliegue-automatico.sh" /srv/despliegue-automatico.sh
# The helpers of that test that play the CI: ci, digest_of, publish, attest, green and image_ref.
HELPERS=$(awk '/^# ci <commit>/ { found = 1 } found { print } /^image_ref\(\)/ { exit }' \
    "$HERE/probar-despliegue.sh")
[[ "$HELPERS" == *$'\ngreen() {'* && "$HELPERS" == *$'\nimage_ref() {'* ]] ||
    fail "probar-despliegue.sh no longer has its helpers between '# ci <commit>' and image_ref()"
printf '%s\n' "FAKE=$FAKE" "IDENTITY=$IDENTITY" "ISSUER=$ISSUER" "$HELPERS" |
    docker exec -i "$SERVER" tee /srv/simulacion.sh >/dev/null
# main of the origin: the real poller and units, the stub of desplegar.sh and a pinned image of cosign.
server_script <<EOF
git init -q -b main /srv/trabajo
mkdir -p /srv/trabajo/infra/staging/systemd
printf '.env.*\n' >/srv/trabajo/.gitignore
echo 'COSIGN_IMAGE=$COSIGN_IMAGE' >/srv/trabajo/infra/staging/imagenes.env
cp /srv/despliegue-automatico.sh /srv/desplegar.sh /srv/trabajo/infra/staging/
cp /srv/unidades/$SERVICE /srv/unidades/$TIMER /srv/trabajo/infra/staging/systemd/
git -C /srv/trabajo add -A
git -C /srv/trabajo -c user.name=prueba -c user.email=prueba@dentasoft.test commit -q -m C0
git clone -q --bare /srv/trabajo $ORIGIN
EOF
C0=$(server git -C /srv/trabajo rev-parse HEAD)
CLONE_URL=$ORIGIN
instalar --repositorio "$REPOSITORY" --desplegado "$C0"
expect_ok "the installer installs the real poller, paused"
check "the poller of the clone is the one of the repository" server cmp "$POLLER" /srv/despliegue-automatico.sh
# The data of the stand-ins, in the directory of the deployment user: the service writes there what it was asked.
# The environment runs the images of C0, as the installer was told.
server_script <<EOF
install -d -o $DEPLOY_USER -g $DEPLOY_USER $FAKE $FAKE/checks $FAKE/attestations $FAKE/registry
cd $FAKE
touch curl.calls docker.calls desplegar.calls fail-dry-run fail-start
echo '$COSIGN_IMAGE' >cosign-image
echo 'ghcr.io/${REPOSITORY%%/*}/dentasoft-backend:$C0' >running.app
echo 'ghcr.io/${REPOSITORY%%/*}/dentasoft-frontend:$C0' >running.frontend
chown $DEPLOY_USER:$DEPLOY_USER curl.calls docker.calls desplegar.calls fail-dry-run fail-start running.*
EOF
# From here on only this test starts the service: the timer would run it once more, at a moment of its own.
server systemctl stop "$TIMER"
C1=$(new_commit C1)
simulate green "$C1"
BACKEND_1=$(simulate image_ref backend "$C1")
FRONTEND_1=$(simulate image_ref frontend "$C1")
start_service
expect_ok "paused, the service ends without error"
expect_output "the poller says that it is paused" "Paused: installed on"
same "and asks nothing" "$(server cat "$FAKE/curl.calls" "$FAKE/docker.calls" "$FAKE/desplegar.calls")" ""
same "the clone has not moved" "$(clone_head)" "$C0"

step "The service deploys a new commit of main under its sandbox"
# The pause file of the installer belongs to the deployment user: the administrator cannot write to it, and
# pauses all the same, because the directory of the state is of the group.
run server runuser -u "$ADMIN" -- bash "$POLLER" pausar "revisión del administrador"
expect_ok "the administrator pauses over the pause file of the installer, without sudo"
run server runuser -u "$ADMIN" -- bash "$POLLER" estado
expect_output "the state shows the reason of the administrator" "revisión del administrador"
run server runuser -u "$ADMIN" -- bash "$POLLER" reanudar
expect_ok "the administrator resumes it, without sudo"
check_not "the pause is gone" server test -e "$STATE/PAUSADO"
start_service
expect_ok "the service ends without error"
expect_output "the poller verified the commit" "Verified: commit $C1"
check "systemd says that it ended well" service_ended success 0
check "the state names the new commit" state_says "COMMIT=$C1"
check "and its backend image, pinned by digest" state_says "BACKEND=$BACKEND_1"
check "and its frontend image, pinned by digest" state_says "FRONTEND=$FRONTEND_1"
check "the state file keeps the group of its directory" is "$STATE/desplegado" 644 "$DEPLOY_USER:$DEPLOY_USER"
same "the clone is at the new commit" "$(clone_head)" "$C1"
same "desplegar.sh ran its prechecks and then the start, from the new commit and with the lock" "$(deployments)" \
    "head=$C1 lock=$LOCK args=--backend $BACKEND_1 --frontend $FRONTEND_1 --dry-run
head=$C1 lock=$LOCK args=--backend $BACKEND_1 --frontend $FRONTEND_1"
check "the lock is next to the secrets file" is "$LOCK" 644 "$DEPLOY_USER:$DEPLOY_USER"
# Compose mounts files of the clone into containers that run as other users.
check "a file the deployment checked out is readable by everyone" \
    is "$CLONE/cambio.txt" 644 "$DEPLOY_USER:$DEPLOY_USER"
check "the secrets file still has mode 600" is "$ENV_DEST" 600 "$DEPLOY_USER:$DEPLOY_USER"
check "the deployment is in the record" recorded "$C1" ok
check "nothing is left in the state directory" no_scratch_left
run server runuser -u "$ADMIN" -- bash "$POLLER" estado
expect_ok "the administrator reads the state, without sudo"
expect_output "it shows the new commit" "deployed commit: $C1"
expect_output "and the record of the deployment" "commit=$C1 resultado=ok"
start_service
expect_ok "with nothing new, the service ends without error"
expect_output "the poller says that it is up to date" "Up to date: $C1"

step "A start that fails goes back to the previous version, still under the sandbox"
C2=$(new_commit C2)
simulate green "$C2"
BACKEND_2=$(simulate image_ref backend "$C2")
FRONTEND_2=$(simulate image_ref frontend "$C2")
server bash -c "echo '$BACKEND_2' >>$FAKE/fail-start; : >$FAKE/desplegar.calls"
start_service
[[ "$CODE" -ne 0 ]] || fail "the service ended without error although the start failed"
pass "the service ends with an error"
check "systemd says that it failed" service_ended exit-code 1
same "desplegar.sh started the new version, and then the previous one from the previous commit" "$(deployments)" \
    "head=$C2 lock=$LOCK args=--backend $BACKEND_2 --frontend $FRONTEND_2 --dry-run
head=$C2 lock=$LOCK args=--backend $BACKEND_2 --frontend $FRONTEND_2
head=$C1 lock=$LOCK args=--backend $BACKEND_1 --frontend $FRONTEND_1"
check "the state still names the previous commit" state_says "COMMIT=$C1"
same "the clone is back at the previous commit" "$(clone_head)" "$C1"
same "the commit that failed is not tried again" "$(server cat "$STATE/fallido")" "$C2"
check "the failure is in the record" recorded "$C2" fallo
check "and so is the way back" recorded "$C1" restaurado
check_not "the automatic deployment did not pause itself" server test -e "$STATE/PAUSADO"
check "nothing is left in the state directory" no_scratch_left
check "the secrets file still has mode 600" is "$ENV_DEST" 600 "$DEPLOY_USER:$DEPLOY_USER"

# Whatever the sandbox denies, the kernel reports with one of these errors, and the poller's commands print it.
server journalctl --sync
run server journalctl --unit "$SERVICE" --no-pager --output cat
no_secret_in_output
[[ -n "$OUTPUT" ]] || fail "the journal has nothing of the service"
DENIED=$(grep -E -i -e 'read-only file system|permission denied|operation not permitted' <<<"$OUTPUT" || true)
[[ -z "$DENIED" ]] || fail "the sandbox denied something to the poller: $DENIED"
pass "nothing the poller did was denied by the sandbox"

pass "no run printed a value of the secrets file"
printf '\n%s checks passed.\n' "$PASSED"
