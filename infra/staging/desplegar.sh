#!/usr/bin/env bash
# Starts or updates the test environment on the home server (infra/compose.staging.yml, M03-T02).
# Documentation: docs/operaciones/entorno-de-pruebas.md.
#
#   1. Prechecks. If one fails, nothing is started: the run ends listing every problem it found.
#   2. With --dry-run, it stops here: it shows what it would start and changes nothing.
#   3. Pulls the images. The first time, downloads the antivirus signatures, on their own, before anything starts.
#   4. Runs `docker compose up -d --wait`.
#   5. Checks that every service is healthy and that only the proxy is published outside the server.
#
# It never stops or removes a container it did not create, and it never deletes a volume. When a container that is
# not part of this environment holds a port the proxy needs, it names the container and stops: stopping it is the
# administrator's decision.
#
# It never prints a value of .env.staging. `docker compose config` does print them: this script only reads its
# output, and nobody should paste it anywhere.
#
# Nothing here names a host, an address or a domain: they come from .env.staging (ADR 0006).
#
# Usage, on the server, from the administration user, without sudo:
#   bash desplegar.sh --backend <image> --frontend <image> --dry-run    shows what it would do, changes nothing
#   bash desplegar.sh --backend <image> --frontend <image>              starts or updates the environment
#   bash desplegar.sh [--dry-run]                                       the same, with the images already running
#   bash desplegar.sh --firmas-antivirus                                only the first download of the signatures
#
# Only one real run at a time: it holds a lock next to the secrets file (<file>.lock), shared with the automatic
# deployment (despliegue-automatico.sh, ADR 0023). Pause that one before deploying by hand.
set -euo pipefail
# The output of docker, ss and ip is parsed: it must not be translated.
export LC_ALL=C LANG=C
# Settings of Compose left in the shell must not change which project or which services this script acts on.
unset COMPOSE_PROJECT_NAME COMPOSE_FILE COMPOSE_PROFILES COMPOSE_ENV_FILES

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
INFRA=$(cd "$HERE/.." && pwd)
readonly INFRA
# probar.sh rewrites this line, SIGNATURES_MINUTES and the list of Compose files in a copy of this script: keep them
# on one line each.
readonly PROJECT=dentasoft-staging
readonly IMAGES_FILE="$HERE/imagenes.env"
# An image of ours is pinned by the commit it was built from (40 hexadecimal digits) or by its digest.
readonly PINNED_PATTERN='^[a-z0-9][a-z0-9._/:-]*(:[0-9a-f]{40}(@sha256:[0-9a-f]{64})?|@sha256:[0-9a-f]{64})$'
readonly PRIVATE_PATTERN='^(10\.|192\.168\.|172\.(1[6-9]|2[0-9]|3[01])\.)'
readonly URL_PATTERN='^https://[a-z0-9-]+(\.[a-z0-9-]+)*$'
readonly REQUIRED=(
    DENTASOFT_URLS_APP DENTASOFT_URLS_API DENTASOFT_URLS_AUTH DENTASOFT_S3_PUBLIC_ENDPOINT STAGING_BIND_ADDRESS
    DENTASOFT_MAIL_FROM
    DENTASOFT_KC_SMTP_HOST DENTASOFT_KC_SMTP_PORT DENTASOFT_KC_SMTP_AUTH DENTASOFT_KC_SMTP_STARTTLS
    DENTASOFT_KC_SMTP_SSL DENTASOFT_S3_REGION DENTASOFT_S3_BUCKET KC_BOOTSTRAP_ADMIN_USERNAME
    POSTGRES_PASSWORD DENTASOFT_DB_OWNER_PASSWORD DENTASOFT_DB_APP_PASSWORD DENTASOFT_DB_PLATFORM_PASSWORD
    KEYCLOAK_DB_PASSWORD KC_BOOTSTRAP_ADMIN_PASSWORD DENTASOFT_KC_BACKEND_CLIENT_SECRET DENTASOFT_REDIS_PASSWORD
    DENTASOFT_RATE_LIMIT_KEY DENTASOFT_S3_ACCESS_KEY DENTASOFT_S3_SECRET_KEY
    DENTASOFT_CRYPTO_FIELD_KEYS DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY DENTASOFT_CRYPTO_BLIND_INDEX_KEY
    DENTASOFT_S3_SSE_KEK DENTASOFT_ERASURE_RECORD_KEY
)

ENV_FILE="$INFRA/.env.staging"
DRY_RUN=0
SIGNATURES_ONLY=0
BACKEND=""
FRONTEND=""
BIND_ADDRESS=""
ADMIN_PORT=""
EDGE_SUBNET=""
CONFIG=""
PROBLEMS=0
WARNINGS=0

usage() {
    cat <<'EOF'
Usage, on the server, from the administration user, without sudo:
  bash desplegar.sh --backend <image> --frontend <image> [--dry-run]
  bash desplegar.sh [--dry-run]

  --backend <image>    backend image, pinned by commit or digest: <registry>/<owner>/dentasoft-backend:<commit>.
  --frontend <image>   frontend image, pinned the same way.
                       Without them, the images of the running environment are used again.
  --fichero-env <path> settings and secrets (default: infra/.env.staging). See generar-env.sh.
  --dry-run            runs the prechecks and shows what would be started. Changes nothing.
  --firmas-antivirus   only downloads the antivirus signatures, if the environment has none yet, and starts nothing
                       else. A normal run does it too, before it starts anything; this does it ahead of time.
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

# value <variable>: its value in the env file, the last one if it is set twice, as Compose reads it. Read as text:
# the file is never executed.
value() {
    sed -n -e "s/^$1=//p" "$ENV_FILE" | tail -n 1
}

# The project and the files are fixed here: -p and -f win over COMPOSE_PROJECT_NAME and COMPOSE_FILE, wherever they
# come from, so this script can never act on the containers or the volumes of another project.
# compose_args: sets COMPOSE_ARGS to them, for the two ways of running docker compose below.
compose_args() {
    COMPOSE_ARGS=(-p "$PROJECT" --project-directory "$INFRA" --env-file "$IMAGES_FILE" --env-file "$ENV_FILE"
        -f "$INFRA/compose.yml" -f "$INFRA/compose.staging.yml")
}
compose() {
    compose_args
    DENTASOFT_BACKEND_IMAGE=$BACKEND DENTASOFT_FRONTEND_IMAGE=$FRONTEND docker compose "${COMPOSE_ARGS[@]}" "$@"
}
# compose_within <duration> <arguments…>: the same, ended after the duration (and killed a minute later if it does not
# stop). timeout runs a program, never a shell function, so it runs docker compose itself.
compose_within() {
    local duration=$1
    shift
    compose_args
    DENTASOFT_BACKEND_IMAGE=$BACKEND DENTASOFT_FRONTEND_IMAGE=$FRONTEND \
        timeout --kill-after 1m "$duration" docker compose "${COMPOSE_ARGS[@]}" "$@"
}

# running_image <service>: the image of the container of this environment that runs the service, if any.
running_image() {
    local id
    id=$(docker ps -q --filter "label=com.docker.compose.project=$PROJECT" \
        --filter "label=com.docker.compose.service=$1" | head -n 1)
    [[ -z "$id" ]] || docker inspect --format '{{.Config.Image}}' "$id"
}

# The antivirus signatures (M05-T02, ADR 0033), in the volume freshclam writes and clamd reads.
readonly SIGNATURES_VOLUME="${PROJECT}_clamav-data"
# The first download is about 200 MB from the ClamAV mirrors, which may be slow or ask to wait.
readonly SIGNATURES_MINUTES=60

# has_signatures: whether the volume holds the three signature files freshclam downloads (main, daily and bytecode,
# in that order): a first download cut after main is not taken for a complete one. Reads the volume, never writes it.
has_signatures() {
    docker volume inspect "$SIGNATURES_VOLUME" >/dev/null 2>&1 || return 1
    docker run --rm --network none --read-only -v "$SIGNATURES_VOLUME:/firmas:ro" --entrypoint sh \
        "$(sed -n 's/^CLAMAV_IMAGE=//p' "$IMAGES_FILE" | tail -n 1)" \
        -c 'for f in main daily bytecode; do test -s "/firmas/$f.cvd" || test -s "/firmas/$f.cld" || exit 1; done' \
        >/dev/null 2>&1
}

# download_signatures: the first download, apart from the start, with its own time limit. freshclam runs once, with
# the settings of its service (its network out, read-only, its memory limit), and ends. Without signatures clamd does
# not start, and every document would wait in PENDING_SCAN; nothing else of the environment depends on it.
download_signatures() {
    section "Antivirus signatures"
    if has_signatures; then
        ok "the antivirus has its signatures; freshclam keeps them up to date"
        return 0
    fi
    note "first download of the antivirus signatures (about 200 MB), up to $SIGNATURES_MINUTES minutes, before" \
        "anything starts"
    local log code=0
    # freshclam once, not its service: it downloads and ends. Its input is /dev/null: under timeout, docker compose
    # runs outside the foreground of the terminal, and reading from it would stop it until the time limit.
    log=$(compose_within "${SIGNATURES_MINUTES}m" run --rm --no-deps -T freshclam freshclam --stdout </dev/null 2>&1) ||
        code=$?
    # A run cut by the time limit may leave its container behind: only this project's one-off containers.
    docker ps -aq --filter "label=com.docker.compose.project=$PROJECT" --filter "label=com.docker.compose.oneoff=True" |
        xargs -r docker rm -f >/dev/null 2>&1 || true
    if [[ "$code" -ne 0 ]] || ! has_signatures; then
        printf '%s\n' "$log" | tail -n 15 | sed 's/^/    | /'
        # 124: timeout ended it. 137: it was killed, by timeout a minute later or for lack of memory.
        if [[ "$code" -eq 124 ]]; then
            die "the antivirus signatures did not download in $SIGNATURES_MINUTES minutes. Nothing new was started." \
                "Try again later with: bash desplegar.sh --firmas-antivirus"
        elif [[ "$code" -eq 137 ]]; then
            die "the download of the antivirus signatures was killed: it did not stop at the time limit, or it ran" \
                "out of memory (see: docker events, dmesg). Nothing new was started. Try again later with: bash" \
                "desplegar.sh --firmas-antivirus"
        fi
        die "the antivirus signatures could not be downloaded (freshclam's last lines above). Nothing new was" \
            "started. Try again later with: bash desplegar.sh --firmas-antivirus"
    fi
    ok "the antivirus signatures are downloaded and checked"
}

# holders <port>: "<container> <host address>" for each container of another project that publishes the port.
holders() {
    local port=$1 id name project ports
    while read -r id; do
        [[ -n "$id" ]] || continue
        project=$(docker inspect --format '{{index .Config.Labels "com.docker.compose.project"}}' "$id")
        [[ "$project" != "$PROJECT" ]] || continue
        name=$(docker inspect --format '{{.Name}}' "$id")
        ports=$(docker port "$id" 2>/dev/null || true)
        printf '%s\n' "$ports" | sed -n -E "s#^.* -> (.*):$port\$#${name#/} \1#p"
    done < <(docker ps -q)
}

# listening <address> <port>: something on the server listens there (or on every address).
listening() {
    ss -H -l -t -n 2>/dev/null | awk '{print $4}' |
        grep -q -E -e "^(0\.0\.0\.0|\*|\[::\]|${1//./\\.}):$2\$"
}

check_port() {
    local address=$1 port=$2 service=$3 mine line found=0 reported=" "
    mine=$(docker ps --filter "label=com.docker.compose.project=$PROJECT" \
        --filter "label=com.docker.compose.service=$service" --format '{{.Ports}}')
    if [[ "$mine" == *"$address:$port->"* ]]; then
        ok "$address:$port is published by this environment's $service"
        return
    fi
    while read -r line; do
        [[ -n "$line" ]] || continue
        local name=${line%% *} where=${line##* }
        # One line per container, even when it holds the port over IPv4 and IPv6.
        [[ "$reported" != *" $name "* ]] || continue
        case $where in
            0.0.0.0 | :: | "[::]" | "$address")
                found=1
                reported+="$name "
                problem "port $port is held by the container '$name' (published on $where), which is not part of" \
                    "this environment. Stop it yourself if you no longer use it: docker stop $name"
                ;;
        esac
    done < <(holders "$port")
    if [[ "$found" -eq 0 ]]; then
        if listening "$address" "$port"; then
            problem "something that is not a container already listens on port $port of $address" \
                "(see: sudo ss -ltnp 'sport = :$port')."
        else
            ok "$address:$port is free"
        fi
    fi
}

while [[ $# -gt 0 ]]; do
    case $1 in
        --backend | --frontend | --fichero-env)
            [[ $# -ge 2 ]] || die "$1 needs a value."
            case $1 in
                --backend) BACKEND=$2 ;;
                --frontend) FRONTEND=$2 ;;
                --fichero-env) ENV_FILE=$2 ;;
            esac
            shift 2
            ;;
        --dry-run)
            DRY_RUN=1
            shift
            ;;
        --firmas-antivirus)
            SIGNATURES_ONLY=1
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

[[ "$EUID" -ne 0 ]] || die "run it as the administration user, without sudo: that user is in the group docker."
command -v docker >/dev/null || die "docker is required."
docker info >/dev/null 2>&1 || die "the Docker daemon does not answer. Is this user in the group docker?"
docker compose version >/dev/null 2>&1 || die "the Docker Compose plugin is required (docker compose)."
[[ -f "$IMAGES_FILE" ]] || die "$IMAGES_FILE is missing."

section "Settings and secrets"
if [[ ! -f "$ENV_FILE" || -L "$ENV_FILE" ]]; then
    die "$ENV_FILE does not exist (or is not a regular file). Create it with generar-env.sh."
fi
# An absolute path from here on: Git and Compose would each resolve a relative one from a different directory.
ENV_FILE="$(cd "$(dirname "$ENV_FILE")" && pwd)/$(basename "$ENV_FILE")"
[[ -O "$ENV_FILE" ]] || die "$ENV_FILE belongs to another user."
# One deployment of this environment at a time (ADR 0023). A real run holds the lock until it ends. The automatic
# deployment (despliegue-automatico.sh) takes the same lock for its whole run and names its descriptor in
# DENTASOFT_DEPLOY_LOCK_FD: when that descriptor is open on the lock file, this run was launched by it and does not
# wait for itself. A dry run changes nothing and takes no lock.
if [[ "$DRY_RUN" -eq 0 ]]; then
    command -v flock >/dev/null || die "flock is required (package util-linux)."
    LOCK_FILE="$ENV_FILE.lock"
    INHERITED=${DENTASOFT_DEPLOY_LOCK_FD:-}
    if [[ "$INHERITED" =~ ^[0-9]+$ && -e "$LOCK_FILE" &&
        "$(readlink -f "/proc/$$/fd/$INHERITED" 2>/dev/null)" == "$(readlink -f "$LOCK_FILE")" ]]; then
        note "launched by the automatic deployment, which holds the lock of the environment"
    else
        exec {LOCK_FD}>>"$LOCK_FILE"
        flock --nonblock "$LOCK_FD" ||
            die "another deployment of this environment is running (the automatic one or one by hand). Nothing was" \
                "started: wait for it to end, or pause the automatic deployment (despliegue-automatico.sh pausar)."
    fi
fi
MODE=$(stat -c %a "$ENV_FILE")
if [[ "$MODE" == 600 ]]; then
    ok "$(basename "$ENV_FILE") has mode 600"
else
    problem "$(basename "$ENV_FILE") has mode $MODE, not 600: fix it with chmod 600 and check who could read it."
fi
if command -v git >/dev/null &&
    git -C "$(dirname "$ENV_FILE")" ls-files --error-unmatch -- "$ENV_FILE" >/dev/null 2>&1; then
    problem "$(basename "$ENV_FILE") is tracked by Git. Remove it from the repository and change every secret in it."
fi
MISSING=()
for name in "${REQUIRED[@]}"; do
    [[ -n "$(value "$name")" ]] || MISSING+=("$name")
done
if [[ ${#MISSING[@]} -eq 0 ]]; then
    ok "the ${#REQUIRED[@]} required variables are set"
else
    problem "not set in $(basename "$ENV_FILE"): ${MISSING[*]}. Run generar-env.sh again: it adds what is missing."
fi
# The keys of the encrypted fields (ADR 0026): a malformed one would only fail when the application starts. Their
# values are never shown. A key that is set but wrong cannot be fixed by generating another one: it is restored
# from the password manager.
FIELD_KEYS=$(value DENTASOFT_CRYPTO_FIELD_KEYS)
ACTIVE_FIELD_KEY=$(value DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY)
if [[ -n "$FIELD_KEYS" && ! "$FIELD_KEYS" =~ ^[1-9][0-9]{0,5}:[0-9a-fA-F]{64}(,[1-9][0-9]{0,5}:[0-9a-fA-F]{64})*$ ]]; then
    problem "DENTASOFT_CRYPTO_FIELD_KEYS is not a list of <version>:<64 hexadecimal digits>: restore it from the password manager."
elif [[ -n "$ACTIVE_FIELD_KEY" && ",$FIELD_KEYS" != *",$ACTIVE_FIELD_KEY:"* ]]; then
    problem "DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY is not one of the versions of DENTASOFT_CRYPTO_FIELD_KEYS."
fi
INDEX_KEY=$(value DENTASOFT_CRYPTO_BLIND_INDEX_KEY)
if [[ -n "$INDEX_KEY" && ! "$INDEX_KEY" =~ ^[0-9a-fA-F]{64}$ ]]; then
    problem "DENTASOFT_CRYPTO_BLIND_INDEX_KEY is not 64 hexadecimal digits: restore it from the password manager."
fi
# The master key of SeaweedFS (ADR 0032): a malformed one would only fail at the first upload of a document. Like the
# keys above, it is restored from the password manager, never generated again.
SSE_KEK=$(value DENTASOFT_S3_SSE_KEK)
if [[ -n "$SSE_KEK" && ! "$SSE_KEK" =~ ^[0-9a-fA-F]{64}$ ]]; then
    problem "DENTASOFT_S3_SSE_KEK is not 64 hexadecimal digits: restore it from the password manager."
fi
# The key of the destruction records (ADR 0039): a malformed one would stop the backend at its start.
RECORD_KEY=$(value DENTASOFT_ERASURE_RECORD_KEY)
if [[ -n "$RECORD_KEY" && ! "$RECORD_KEY" =~ ^[0-9a-fA-F]{64}$ ]]; then
    problem "DENTASOFT_ERASURE_RECORD_KEY is not 64 hexadecimal digits: restore it from the password manager."
fi
unset FIELD_KEYS ACTIVE_FIELD_KEY INDEX_KEY SSE_KEK RECORD_KEY
# Compose reads its own settings from the env file too. They are never needed there, and COMPOSE_PROFILES would
# start services this environment does not have.
if grep -q -E '^[[:space:]]*(export[[:space:]]+)?COMPOSE_' "$ENV_FILE"; then
    problem "$(basename "$ENV_FILE") sets a COMPOSE_ variable. Remove it: this script fixes the project and its files."
fi
if [[ "$(value DENTASOFT_KC_SMTP_AUTH)" == true && -z "$(value DENTASOFT_KC_SMTP_PASSWORD)" ]]; then
    problem "SMTP asks for authentication but DENTASOFT_KC_SMTP_PASSWORD is empty."
fi
for name in DENTASOFT_URLS_APP DENTASOFT_URLS_API DENTASOFT_URLS_AUTH DENTASOFT_S3_PUBLIC_ENDPOINT; do
    [[ "$(value "$name")" =~ $URL_PATTERN ]] ||
        problem "$name must be an https URL with a lowercase hostname and no port or path."
done

section "Images"
[[ -n "$BACKEND" ]] || BACKEND=$(running_image app)
[[ -n "$FRONTEND" ]] || FRONTEND=$(running_image frontend)
for pair in "backend:$BACKEND" "frontend:$FRONTEND"; do
    what=${pair%%:*}
    image=${pair#*:}
    if [[ -z "$image" ]]; then
        problem "no $what image: pass --$what <image> (nothing of this environment is running to take it from)."
    elif [[ "$image" =~ $PINNED_PATTERN ]]; then
        ok "$what: $image"
    else
        problem "the $what image must be pinned by its commit (:<40 hexadecimal digits>) or its digest" \
            "(@sha256:…), never latest or a moving tag: $image"
    fi
done
UNPINNED=0
while IFS='=' read -r name image; do
    [[ "$name" == *_IMAGE ]] || continue
    if [[ ! "$image" =~ ^[^:@[:space:]]+:[^:@[:space:]]+@sha256:[0-9a-f]{64}$ || "$image" == *:latest@* ]]; then
        UNPINNED=$((UNPINNED + 1))
        problem "$name in imagenes.env must be pinned as <image>:<tag>@sha256:<digest>, never latest."
    fi
done < <(grep -v -e '^[[:space:]]*#' "$IMAGES_FILE")
[[ "$UNPINNED" -gt 0 ]] || ok "the third-party images are pinned by tag and digest"

section "Network"
BIND_ADDRESS=$(value STAGING_BIND_ADDRESS)
ADMIN_PORT=$(value STAGING_KEYCLOAK_ADMIN_PORT)
ADMIN_PORT=${ADMIN_PORT:-8180}
EDGE_SUBNET=$(value STAGING_EDGE_SUBNET)
EDGE_SUBNET=${EDGE_SUBNET:-172.31.250.0/24}
if [[ ! "$BIND_ADDRESS" =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}$ || ! "$BIND_ADDRESS" =~ $PRIVATE_PATTERN ]]; then
    problem "STAGING_BIND_ADDRESS must be a private IPv4 address (10.x, 172.16-31.x or 192.168.x), never 0.0.0.0:" \
        "the proxy is published there and nowhere else."
elif ! ip -4 -o addr show 2>/dev/null | awk '{print $4}' | cut -d/ -f1 | grep -q -x -F -e "$BIND_ADDRESS"; then
    problem "STAGING_BIND_ADDRESS is not an address of this server (see: ip -4 addr)."
else
    ok "the proxy will listen on the server's address in the home network, port 443, and nowhere else"
    check_port "$BIND_ADDRESS" 443 proxy
fi
if [[ "$ADMIN_PORT" == 9000 ]]; then
    problem "STAGING_KEYCLOAK_ADMIN_PORT cannot be 9000: other containers of this server use it."
else
    check_port 127.0.0.1 "$ADMIN_PORT" keycloak
fi
# Informative: the proxy does not use port 80, but a container holding it is published to the whole network.
# One line per container, even when it holds the port over IPv4 and IPv6.
while read -r name; do
    [[ -n "$name" ]] || continue
    note "port 80 is published by the container '$name', which is not part of this environment. The proxy" \
        "does not need it; stop that container yourself if you no longer use it."
done < <(holders 80 | cut -d ' ' -f 1 | sort -u)
# The subnet of the proxy's network must be free, unless it is this environment's own network.
OVERLAP=""
while read -r network; do
    [[ -n "$network" ]] || continue
    [[ "$(docker network inspect --format '{{index .Labels "com.docker.compose.project"}}' "$network")" != "$PROJECT" ]] ||
        continue
    if docker network inspect --format '{{range .IPAM.Config}}{{.Subnet}} {{end}}' "$network" |
        tr ' ' '\n' | grep -q -x -F -e "$EDGE_SUBNET"; then
        OVERLAP=$(docker network inspect --format '{{.Name}}' "$network")
    fi
done < <(docker network ls -q)
if [[ -n "$OVERLAP" ]]; then
    problem "the Docker network '$OVERLAP' already uses $EDGE_SUBNET. Set STAGING_EDGE_SUBNET," \
        "STAGING_EDGE_RANGE (the part of it Docker hands out) and STAGING_PROXY_ADDRESS (an address of the" \
        "subnet outside that range) in $(basename "$ENV_FILE")."
else
    ok "the proxy's network $EDGE_SUBNET is not used by another Docker network"
fi
for name in DENTASOFT_URLS_APP DENTASOFT_URLS_API DENTASOFT_URLS_AUTH DENTASOFT_S3_PUBLIC_ENDPOINT; do
    host=$(value "$name")
    host=${host#https://}
    resolved=$(getent ahostsv4 "$host" 2>/dev/null | awk 'NR==1 {print $1}' || true)
    if [[ "$resolved" == "$BIND_ADDRESS" ]]; then
        ok "the hostname of $name resolves to the server's address"
    else
        warn "the hostname of $name does not resolve to the server's address from here. Devices need it in the" \
            "router's DNS (docs/operaciones/entorno-de-pruebas.md)."
    fi
done

section "Containers that are not part of this environment"
OTHERS=0
while read -r id; do
    [[ -n "$id" ]] || continue
    [[ "$(docker inspect --format '{{index .Config.Labels "com.docker.compose.project"}}' "$id")" != "$PROJECT" ]] ||
        continue
    exposed=$(docker port "$id" 2>/dev/null | sed -n -E 's#^.* -> (0\.0\.0\.0|\[::\]|::):([0-9]+)$#\2#p' |
        sort -u -n | tr '\n' ' ')
    [[ -n "$exposed" ]] || continue
    OTHERS=$((OTHERS + 1))
    note "'$(docker inspect --format '{{.Name}}' "$id" | sed 's#^/##')' publishes on every interface: ${exposed% }." \
        "Docker bypasses ufw. This script does not touch it."
done < <(docker ps -q)
[[ "$OTHERS" -gt 0 ]] || ok "no other container publishes a port on every interface"

section "Compose"
if [[ "$PROBLEMS" -gt 0 ]]; then
    note "skipped: fix the problems above first."
elif ! CONFIG=$(compose config 2>&1); then
    # The error of Compose is never shown: when a line of the env file is malformed (an unclosed quote, a `${`),
    # it quotes the value of that line, which may be a secret. Only the line number is taken from it.
    WHERE=$(printf '%s\n' "$CONFIG" | grep -o -E 'line [0-9]+' | head -n 1 || true)
    problem "docker compose does not accept the configuration${WHERE:+ ($(basename "$ENV_FILE"), $WHERE)}. Its" \
        "message is not shown here, because it can quote a secret. A value with quotes, spaces, \$ or # is the" \
        "usual cause. To read the message, run in your own terminal, from infra/: docker compose --env-file" \
        "staging/imagenes.env --env-file $(basename "$ENV_FILE") -f compose.yml -f compose.staging.yml config --quiet"
    CONFIG=""
else
    ok "docker compose accepts the configuration"
    # Published ports, as "<host address>:<port>" (an empty address means every interface).
    PUBLISHED=$(printf '%s\n' "$CONFIG" | awk '
        /^ +- mode: / { if (seen) print ip ":" port; seen = 1; ip = ""; port = "" }
        seen && /^ +host_ip: / { ip = $2 }
        seen && /^ +published: / { gsub(/"/, "", $2); port = $2 }
        seen && /^  [a-z]/ { print ip ":" port; seen = 0 }
        END { if (seen) print ip ":" port }' | sort -u)
    EXPECTED=$(printf '%s\n' "127.0.0.1:$ADMIN_PORT" "$BIND_ADDRESS:443" | sort -u)
    if [[ "$PUBLISHED" == "$EXPECTED" ]]; then
        ok "only the proxy is published outside the server; Keycloak's console only on 127.0.0.1:$ADMIN_PORT"
    else
        problem "the configuration publishes other ports than the proxy's 443 and 127.0.0.1:$ADMIN_PORT:" \
            "$(printf '%s' "$PUBLISHED" | tr '\n' ' ')"
    fi
    # Memory: the limits of every service, against what the server has.
    LIMITS=$(printf '%s\n' "$CONFIG" | awk '/^ +memory: / { gsub(/"/, "", $2); sum += $2 } END { printf "%d", sum / 1048576 }')
    TOTAL=$(awk '/^MemTotal:/ { printf "%d", $2 / 1024 }' /proc/meminfo)
    AVAILABLE=$(awk '/^MemAvailable:/ { printf "%d", $2 / 1024 }' /proc/meminfo)
    # What this environment already uses is free again when its containers are replaced.
    if [[ "$LIMITS" -ge "$TOTAL" ]]; then
        problem "the memory limits add up to $LIMITS MB and the server has $TOTAL MB."
    elif [[ "$LIMITS" -ge "$AVAILABLE" && -z "$(running_image app)" ]]; then
        warn "the memory limits add up to $LIMITS MB and the server has $AVAILABLE MB available of $TOTAL MB: the" \
            "environment fits only while its services stay below their limits."
    else
        ok "memory limits: $LIMITS MB in total; the server has $AVAILABLE MB available of $TOTAL MB"
    fi
fi

section "Summary"
if [[ "$PROBLEMS" -gt 0 ]]; then
    echo "$PROBLEMS problem(s), $WARNINGS warning(s). Nothing was started."
    exit 1
fi
if [[ "$DRY_RUN" -eq 1 && "$SIGNATURES_ONLY" -eq 1 ]]; then
    if has_signatures; then
        echo "Dry run: the antivirus already has its signatures; a real run would do nothing."
    else
        echo "Dry run: a real run would download the antivirus signatures, up to $SIGNATURES_MINUTES minutes, and" \
            "start nothing else."
    fi
    echo "Nothing was started or changed."
    exit 0
fi
if [[ "$DRY_RUN" -eq 1 ]]; then
    if ! has_signatures; then
        note "the antivirus has no signatures yet: a real run downloads them first, up to $SIGNATURES_MINUTES" \
            "minutes, before it starts anything (or ahead of time: bash desplegar.sh --firmas-antivirus)."
    fi
    echo "Dry run: 0 problem(s), $WARNINGS warning(s). It would pull the images and run:"
    echo "  docker compose up -d --wait    (project $PROJECT: $(compose config --services | sort | tr '\n' ' '))"
    echo "Nothing was started or changed."
    exit 0
fi

if [[ "$SIGNATURES_ONLY" -eq 1 ]]; then
    compose pull --quiet freshclam ||
        die "the image of freshclam could not be pulled. Nothing was started or changed: check the network."
    download_signatures
    echo "Only the antivirus signatures: nothing else was started or changed."
    exit 0
fi

section "Start"
compose pull --quiet ||
    die "the images could not be pulled. Nothing was started or changed: check the image names and the network."
download_signatures
if ! compose up -d --wait; then
    # Service, state and health only: nothing of the env file.
    compose ps --all --format 'table {{.Service}}\t{{.State}}\t{{.Health}}' || true
    die "the environment did not start, or a service is not healthy (table above). Nothing is rolled back: the" \
        "containers stay as they are, for you to look at (docker compose -p $PROJECT logs <service>, which may" \
        "show personal data). To go back, run this script again with the previous images."
fi

section "After the start"
UNHEALTHY=$(compose ps --format '{{.Service}} {{.Health}}' | awk '$2 != "healthy" { print $1 }' | tr '\n' ' ')
if [[ -n "$UNHEALTHY" ]]; then
    problem "not healthy: $UNHEALTHY(see: docker compose -p $PROJECT logs <service>, which may show personal data)."
else
    ok "every service is healthy"
fi
# What Docker really published, not what the configuration says.
ACTUAL=""
while read -r id; do
    [[ -n "$id" ]] || continue
    ACTUAL+=$(docker port "$id" 2>/dev/null | sed -n -E 's#^.* -> (.*)$#\1#p')$'\n'
done < <(docker ps -q --filter "label=com.docker.compose.project=$PROJECT")
ACTUAL=$(printf '%s' "$ACTUAL" | sed '/^$/d' | sort -u)
if [[ "$ACTUAL" == "$EXPECTED" ]]; then
    ok "published: the proxy on the home network address, port 443, and Keycloak's console on 127.0.0.1:$ADMIN_PORT"
else
    problem "Docker published something else: $(printf '%s' "$ACTUAL" | tr '\n' ' ')"
fi

section "Summary"
if [[ "$PROBLEMS" -gt 0 ]]; then
    echo "$PROBLEMS problem(s), $WARNINGS warning(s). The environment is started but needs attention."
    exit 1
fi
echo "The test environment is running. 0 problem(s), $WARNINGS warning(s)."
