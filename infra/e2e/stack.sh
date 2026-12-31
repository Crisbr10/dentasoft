#!/usr/bin/env bash
# Starts, tests and removes the stack of the end-to-end tests (infra/compose.e2e.yml, ADR 0024).
# The same commands run on a developer's computer (Linux, or Git Bash on Windows) and in the CI:
#
#   bash infra/e2e/stack.sh up        builds the images if none is given and starts the stack
#   bash infra/e2e/stack.sh test      runs Playwright in its container; extra arguments go to it
#   bash infra/e2e/stack.sh guia      takes the captures of the user guide again (docs/guia/capturas)
#   bash infra/e2e/stack.sh logs      prints the logs of every service
#   bash infra/e2e/stack.sh down      removes the containers, the volumes and the generated secrets
#
# Nothing is published on the host and the Compose project is its own (dentasoft-e2e), so it runs
# next to the local development stack without touching its containers, volumes or ports.
#
# Every password and key is generated here with `openssl rand`, kept in .stack/e2e.env (not in Git,
# mode 600) and removed by `down`. They protect nothing: the stack only holds invented data.
set -euo pipefail
export LC_ALL=C LANG=C
# Git Bash rewrites arguments that look like Unix paths, such as the ones inside a container.
export MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL='*'
umask 077

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
readonly PROJECT=dentasoft-e2e
# Relative to infra/, where every command below runs: Compose and Docker receive no absolute path.
readonly STATE=e2e/.stack
readonly ENV_FILE=$STATE/e2e.env
readonly CA_FILE=$STATE/caddy-root.crt
readonly CA_IN_PROXY=/data/caddy/pki/authorities/local/root.crt
readonly TESTS_CONTAINER=dentasoft-e2e-tests-run
readonly RESULTS=../e2e/test-results
readonly REPORT=../e2e/playwright-report
readonly CAPTURES=../docs/guia/capturas
# Reserved hostnames (RFC 6761) that only exist inside the stack's network. 8443 is the port the
# proxy listens on inside its container: nothing publishes it.
readonly HOST_APP=app.dentasoft.test
readonly HOST_API=api.dentasoft.test
readonly HOST_AUTH=auth.dentasoft.test
readonly HOST_STORAGE=s3.dentasoft.test
readonly PORT=8443

BACKEND_IMAGE=""
FRONTEND_IMAGE=""
WRITE_CAPTURES=false

usage() {
    cat <<'EOF'
Usage:
  bash infra/e2e/stack.sh up [--backend <image>] [--frontend <image>]
  bash infra/e2e/stack.sh test [arguments for `playwright test`]
  bash infra/e2e/stack.sh guia
  bash infra/e2e/stack.sh logs
  bash infra/e2e/stack.sh down

up     without --backend or --frontend, builds that image from the working tree.
test   builds the image of the tests unless E2E_TESTS_IMAGE names one, and leaves the report in
       e2e/playwright-report and the traces of the failed tests in e2e/test-results. The
       screenshots of tests/screens.spec.ts (`test --grep @screens` runs only that one) and their
       axe findings are in e2e/test-results/screens, which is copied out like the rest of it.
guia   follows the pages of the user guide and writes in docs/guia/capturas the captures that are
       new or look different. The other commands never write there.
EOF
}

die() {
    echo "ERROR: $*" >&2
    exit 1
}

compose() {
    docker compose --project-name "$PROJECT" \
        --env-file staging/imagenes.env --env-file e2e/imagenes.env --env-file "$ENV_FILE" \
        -f compose.yml -f compose.staging.yml -f compose.e2e.yml "$@"
}

secret() {
    local bytes=$1 value
    value=$(openssl rand -hex "$bytes")
    [[ ${#value} -eq $((bytes * 2)) ]] || die "openssl rand did not return $bytes bytes."
    printf '%s' "$value"
}

# Written once: the volumes keep these passwords, so a second `up` must find the same file.
write_env() {
    local generated="" entry name value
    # Generated before the file is written, and not inside its heredoc: there a failed `secret`
    # would only end its own subshell, and the file would carry an empty password.
    for entry in \
        POSTGRES_PASSWORD:32 \
        DENTASOFT_DB_OWNER_PASSWORD:32 \
        DENTASOFT_DB_APP_PASSWORD:32 \
        DENTASOFT_DB_PLATFORM_PASSWORD:32 \
        KEYCLOAK_DB_PASSWORD:32 \
        KC_BOOTSTRAP_ADMIN_PASSWORD:32 \
        DENTASOFT_KC_BACKEND_CLIENT_SECRET:32 \
        DENTASOFT_KC_LOCAL_USERS_PASSWORD:16 \
        DENTASOFT_REDIS_PASSWORD:32 \
        DENTASOFT_RATE_LIMIT_KEY:32 \
        DENTASOFT_CRYPTO_BLIND_INDEX_KEY:32 \
        DENTASOFT_ERASURE_RECORD_KEY:32 \
        DENTASOFT_S3_ACCESS_KEY:10 \
        DENTASOFT_S3_SECRET_KEY:20 \
        DENTASOFT_S3_SSE_KEK:32; do
        name=${entry%:*}
        value=$(secret "${entry#*:}") || die "could not generate $name."
        generated+="$name=$value"$'\n'
    done
    # The key of the encrypted fields of patients goes with its version (ADR 0026).
    value=$(secret 32) || die "could not generate DENTASOFT_CRYPTO_FIELD_KEYS."
    generated+="DENTASOFT_CRYPTO_FIELD_KEYS=1:$value"$'\n'
    generated+="DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY=1"$'\n'
    mkdir -p "$STATE"
    cat >"$ENV_FILE" <<EOF
DENTASOFT_BACKEND_IMAGE=$BACKEND_IMAGE
DENTASOFT_FRONTEND_IMAGE=$FRONTEND_IMAGE
DENTASOFT_URLS_APP=https://$HOST_APP:$PORT
DENTASOFT_URLS_API=https://$HOST_API:$PORT
DENTASOFT_URLS_AUTH=https://$HOST_AUTH:$PORT
# The downloads of documents (M05-T03): the proxy forwards them to storage-relay.
DENTASOFT_S3_PUBLIC_ENDPOINT=https://$HOST_STORAGE:$PORT
E2E_HOST_APP=$HOST_APP
E2E_HOST_API=$HOST_API
E2E_HOST_AUTH=$HOST_AUTH
E2E_HOST_STORAGE=$HOST_STORAGE
# compose.staging.yml asks for it, but compose.e2e.yml publishes no port.
STAGING_BIND_ADDRESS=127.0.0.1
# A subnet of its own, so this stack can run on a machine that also runs the test environment.
STAGING_EDGE_SUBNET=172.31.251.0/24
STAGING_EDGE_RANGE=172.31.251.128/25
STAGING_PROXY_ADDRESS=172.31.251.2
DENTASOFT_MAIL_FROM=no-reply@dentasoft.test
# compose.yml asks for them; compose.e2e.yml fixes the real values to Mailpit.
DENTASOFT_KC_SMTP_HOST=mailpit
DENTASOFT_KC_SMTP_PORT=1025
DENTASOFT_KC_SMTP_AUTH=false
DENTASOFT_KC_SMTP_STARTTLS=false
DENTASOFT_KC_SMTP_SSL=false
DENTASOFT_S3_REGION=us-east-1
DENTASOFT_S3_BUCKET=dentasoft-e2e-documents
KC_BOOTSTRAP_ADMIN_USERNAME=bootstrap-admin
EOF
    printf '%s' "$generated" >>"$ENV_FILE"
}

# Caddy creates its certificate authority when it starts, a moment after its health check passes.
copy_ca() {
    local deadline=$((SECONDS + 60))
    until compose exec -T proxy test -s "$CA_IN_PROXY" 2>/dev/null; do
        [[ $SECONDS -lt $deadline ]] || die "the proxy has not created its certificate authority after 60 s."
        sleep 1
    done
    compose cp "proxy:$CA_IN_PROXY" "$CA_FILE" >/dev/null
    # A public certificate: the user of the tests container, which is not this one, must read it.
    chmod 644 "$CA_FILE"
    chmod 711 "$STATE"
}

up() {
    while [[ $# -gt 0 ]]; do
        case $1 in
            --backend | --frontend)
                [[ $# -ge 2 ]] || die "$1 needs an image."
                if [[ $1 == --backend ]]; then BACKEND_IMAGE=$2; else FRONTEND_IMAGE=$2; fi
                shift 2
                ;;
            *) die "unknown option for up: $1" ;;
        esac
    done
    [[ ! -e "$ENV_FILE" ]] || die "the stack already exists: run 'down' first to start from scratch."
    if [[ -z "$BACKEND_IMAGE" ]]; then
        BACKEND_IMAGE=dentasoft-backend:e2e
        docker build --tag "$BACKEND_IMAGE" ../backend
    fi
    if [[ -z "$FRONTEND_IMAGE" ]]; then
        FRONTEND_IMAGE=dentasoft-frontend:e2e
        docker build --tag "$FRONTEND_IMAGE" --build-context guia=../docs/guia ../frontend
    fi
    write_env
    # Keycloak builds its optimised server on the first start: allow for a slow machine.
    compose up --detach --wait --wait-timeout 600
    copy_ca
    echo "The stack is up. Run the tests with: bash infra/e2e/stack.sh test"
}

# The captures are written only by a run that ends well: a page is never left half updated.
guide() {
    [[ $# -eq 0 ]] || die "guia takes no arguments: it always follows every page."
    WRITE_CAPTURES=true
    run_tests --project guide --update-snapshots=changed
}

run_tests() {
    [[ -s "$CA_FILE" ]] || die "the stack is not up: run 'up' first."
    if [[ -z "${E2E_TESTS_IMAGE:-}" ]]; then
        compose --profile tests build tests
    fi
    docker rm --force "$TESTS_CONTAINER" >/dev/null 2>&1 || true
    rm -rf "$RESULTS" "$REPORT"
    # Docker would create a missing folder itself, as root. The user of the container reads it.
    (umask 022 && mkdir -p "$CAPTURES")
    local status=0
    compose --profile tests run --name "$TESTS_CONTAINER" --no-deps tests "$@" || status=$?
    # The report marks the tests that only passed on the retry, so it is copied out on success too.
    # So are the screenshots, which are in test-results/screens: that is what the CI keeps.
    docker cp "$TESTS_CONTAINER:/e2e/playwright-report" "$REPORT" >/dev/null 2>&1 || true
    docker cp "$TESTS_CONTAINER:/e2e/test-results" "$RESULTS" >/dev/null 2>&1 || true
    if [[ $WRITE_CAPTURES == true && $status -eq 0 ]]; then
        docker cp "$TESTS_CONTAINER:/e2e/guide-captures/." "$CAPTURES" >/dev/null
    fi
    docker rm --force "$TESTS_CONTAINER" >/dev/null
    return "$status"
}

# Prints the ids of this project's objects of one kind (container, volume or network).
project_objects() {
    local list=(ps --all)
    [[ $1 == container ]] || list=("$1" ls)
    docker "${list[@]}" --quiet --filter "label=com.docker.compose.project=$PROJECT"
}

down() {
    local containers volumes networks
    docker rm --force "$TESTS_CONTAINER" >/dev/null 2>&1 || true
    # By the Compose project's label, not with "compose down": Compose needs every variable of
    # e2e.env, and a stack started by an older version of this script may lack one. Only this
    # project's objects: the Compose project name is fixed above.
    mapfile -t containers < <(project_objects container)
    [[ ${#containers[@]} -eq 0 ]] || docker rm --force "${containers[@]}" >/dev/null
    mapfile -t volumes < <(project_objects volume)
    [[ ${#volumes[@]} -eq 0 ]] || docker volume rm "${volumes[@]}" >/dev/null
    mapfile -t networks < <(project_objects network)
    [[ ${#networks[@]} -eq 0 ]] || docker network rm "${networks[@]}" >/dev/null
    rm -rf "$STATE"
}

[[ $# -ge 1 ]] || {
    usage
    exit 2
}
command=$1
shift
cd "$HERE/.."
case $command in
    up) up "$@" ;;
    test) run_tests "$@" ;;
    guia) guide "$@" ;;
    logs)
        [[ -e "$ENV_FILE" ]] || die "the stack is not up."
        compose logs --no-color --timestamps
        ;;
    down) down ;;
    -h | --help) usage ;;
    *)
        usage
        exit 2
        ;;
esac
