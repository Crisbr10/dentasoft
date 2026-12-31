#!/usr/bin/env bash
# Tests the frontend image for real: it runs the container as the test environment does (read-only, no capabilities,
# unprivileged user, memory limit) and asks it over HTTP. Nothing outside those containers is touched, and they are
# removed at the end.
#
# It checks that:
#   - /config.json carries the URLs of the container's variables, and the Content-Security-Policy their origins:
#     the API and Keycloak in connect-src, the document downloads in img-src and frame-src only;
#   - the security headers are sent and the server software is not named;
#   - an app route answers index.html and a missing file answers 404;
#   - hashed files are cached for good, config.json and index.html never;
#   - the container refuses to start without the URLs or with one that is not a plain https URL, and its message
#     never repeats the value.
#
# Usage, from the repository root:
#   bash frontend/docker/probar-imagen.sh            builds the image from frontend/ and tests it
#   bash frontend/docker/probar-imagen.sh <image>    tests an image that already exists
set -euo pipefail
# Git Bash on Windows would turn the container paths of docker commands into Windows paths.
export MSYS_NO_PATHCONV=1

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
readonly RUN_ID="frontend-prueba-$$"
readonly API_URL=https://api.dentasoft.test/base
readonly AUTH_URL=https://auth.dentasoft.test
# With a port, as in the end-to-end stack: the origin keeps it.
readonly STORAGE_URL=https://s3.dentasoft.test:8443
# How the test environment runs it (infra/compose.staging.yml).
readonly HARDENING=(--read-only --tmpfs "/tmp:size=16m,mode=1777" --cap-drop ALL
    --security-opt no-new-privileges:true --memory 64m)

IMAGE=${1:-}
PASSED=0
BASE=""
BODY=""
HEADERS=""
STATUS=""

cleanup() {
    docker ps -aq --filter "name=$RUN_ID" | xargs -r docker rm -f >/dev/null 2>&1 || true
}
trap cleanup EXIT

step() { printf '\n--- %s\n' "$*"; }
pass() {
    PASSED=$((PASSED + 1))
    echo "  pass  $*"
}
fail() {
    echo "  FAIL  $*" >&2
    exit 1
}

# get <path>: fills STATUS, HEADERS (lowercase names, no carriage returns) and BODY.
get() {
    local raw
    raw=$(curl --silent --show-error --include --max-time 10 "$BASE$1")
    STATUS=$(printf '%s\n' "$raw" | sed -n '1s/^HTTP[^ ]* \([0-9]*\).*/\1/p')
    HEADERS=$(printf '%s\n' "$raw" | tr -d '\r' | sed -n '2,/^$/p' | sed -E 's/^([^:]+):/\L\1:/')
    BODY=$(printf '%s\n' "$raw" | tr -d '\r' | sed '1,/^$/d')
}
header() {
    printf '%s\n' "$HEADERS" | sed -n "s/^$1: //p"
}
expect_header() {
    local actual
    actual=$(header "$1")
    [[ "$actual" == "$2" ]] || fail "$3: header $1 is '$actual', expected '$2'"
    pass "$3"
}
expect_status() {
    [[ "$STATUS" == "$1" ]] || fail "$2: status $STATUS, expected $1"
    pass "$2"
}

# start <name> <variables…>: runs the container in the background with those variables.
start() {
    local name=$1
    shift
    local variables=()
    local variable
    for variable in "$@"; do
        variables+=(-e "$variable")
    done
    docker run -d --name "$RUN_ID-$name" "${HARDENING[@]}" -p 127.0.0.1::8080 "${variables[@]}" "$IMAGE" >/dev/null
}
wait_healthy() {
    local name="$RUN_ID-$1" state
    for _ in $(seq 1 60); do
        state=$(docker inspect --format '{{.State.Health.Status}}' "$name")
        if [[ "$state" == healthy ]]; then
            BASE="http://$(docker port "$name" 8080/tcp | head -n 1)"
            return 0
        fi
        sleep 1
    done
    docker logs "$name" >&2 || true
    fail "the container $1 did not become healthy"
}

# refuses <what> <variable the message must name> <text the message must not repeat> <variables…>
refuses() {
    local what=$1 named=$2 secret=$3 name="$RUN_ID-rechazo" output code running=true
    shift 3
    local variables=()
    local variable
    for variable in "$@"; do
        variables+=(-e "$variable")
    done
    # In the background and with a time limit: a container that accepts the value keeps serving and never exits.
    docker run -d --name "$name" "${HARDENING[@]}" "${variables[@]}" "$IMAGE" >/dev/null
    for _ in $(seq 1 20); do
        running=$(docker inspect --format '{{.State.Running}}' "$name")
        [[ "$running" == true ]] || break
        sleep 0.5
    done
    output=$(docker logs "$name" 2>&1)
    code=$(docker inspect --format '{{.State.ExitCode}}' "$name")
    docker rm -f "$name" >/dev/null
    [[ "$running" != true ]] || fail "$what: the container started"
    [[ "$code" -ne 0 ]] || fail "$what: the container ended without an error"
    [[ "$output" == *"ERROR: $named "* ]] || fail "$what: the message does not name $named: $output"
    if [[ -n "$secret" && "$output" == *"$secret"* ]]; then
        fail "$what: the message repeats the value"
    fi
    pass "refused: $what"
}

command -v docker >/dev/null || fail "docker is required"
command -v curl >/dev/null || fail "curl is required"

if [[ -z "$IMAGE" ]]; then
    IMAGE=dentasoft-frontend:prueba
    step "Build $IMAGE"
    # Relative paths, which Git Bash passes to Docker as they are.
    (cd "$HERE/../.." && docker build --quiet --tag "$IMAGE" --build-context guia=docs/guia frontend) >/dev/null
    pass "image built"
fi

step "Runtime configuration and headers"
start app "DENTASOFT_URLS_API=$API_URL/" "DENTASOFT_URLS_AUTH=$AUTH_URL" "DENTASOFT_S3_PUBLIC_ENDPOINT=$STORAGE_URL/"
wait_healthy app
pass "starts read-only, without capabilities and within 64 MB"

get /config.json
expect_status 200 "config.json is served"
[[ "$BODY" == "{\"apiUrl\":\"$API_URL\",\"authUrl\":\"$AUTH_URL\",\"storageUrl\":\"$STORAGE_URL\"}" ]] ||
    fail "config.json is not the URLs of the variables, without the trailing slash: $BODY"
pass "config.json carries the URLs of the variables, without the trailing slash"
expect_header content-type application/json "config.json is JSON"
expect_header cache-control no-cache "config.json is never cached"

get /
expect_status 200 "the app is served"
[[ "$BODY" == *"<app-root>"* ]] || fail "/ is not index.html"
expect_header cache-control no-cache "index.html is always revalidated"
CSP=$(header content-security-policy)
[[ "$CSP" == *"connect-src 'self' https://api.dentasoft.test https://auth.dentasoft.test;"* ]] ||
    fail "connect-src does not list the two origins: $CSP"
pass "connect-src lists the origins of the two URLs and nothing else"
[[ "$CSP" == *"img-src 'self' data: https://s3.dentasoft.test:8443;"* && "$CSP" == *"frame-src https://s3.dentasoft.test:8443;"* ]] ||
    fail "img-src and frame-src do not list the origin of the document downloads: $CSP"
[[ "$(printf '%s' "$CSP" | grep -o 's3\.dentasoft\.test' | wc -l)" -eq 2 ]] ||
    fail "the origin of the document downloads is in more directives than img-src and frame-src: $CSP"
pass "img-src and frame-src list the origin of the document downloads, and no other directive does"
[[ "$CSP" == "default-src 'self';"*"frame-ancestors 'none'; upgrade-insecure-requests" ]] ||
    fail "the policy is not complete: $CSP"
pass "the policy starts at default-src 'self' and forbids framing"
expect_header x-content-type-options nosniff "X-Content-Type-Options"
expect_header x-frame-options DENY "X-Frame-Options"
expect_header referrer-policy strict-origin-when-cross-origin "Referrer-Policy"
expect_header cross-origin-opener-policy same-origin "Cross-Origin-Opener-Policy"
[[ -z "$(header server)" ]] || fail "the Server header is sent"
pass "no Server header"
[[ -z "$(header strict-transport-security)" ]] || fail "the image sends Strict-Transport-Security"
pass "Strict-Transport-Security is left to the reverse proxy"

HASHED=$(printf '%s\n' "$BODY" | grep -o 'main-[A-Za-z0-9_-]*\.js' | head -n 1)
[[ -n "$HASHED" ]] || fail "index.html names no main-<hash>.js"
get "/$HASHED"
expect_status 200 "the hashed bundle is served"
expect_header cache-control "public, max-age=31536000, immutable" "hashed files are cached for good"

step "Routes and missing files"
get /configuracion/usuarios
expect_status 200 "an app route answers 200"
[[ "$BODY" == *"<app-root>"* ]] || fail "an app route is not index.html"
pass "an app route answers index.html"
get /ayuda/dar-una-cita
[[ "$BODY" == *"<app-root>"* ]] || fail "a guide of the Help is not index.html"
pass "a guide of the Help answers index.html"
# Not `| head -n 1`: it closes the pipe early, and with pipefail that sometimes ends this script.
CAPTURES=$(docker exec "$RUN_ID-app" find /srv/media/guia -name '*.png')
CAPTURE=${CAPTURES%%$'\n'*}
[[ -n "$CAPTURE" ]] || fail "the image has no captures of the user guide"
get "/media/guia/$(basename "$CAPTURE")"
expect_status 200 "a capture of the user guide is served"
expect_header content-type image/png "a capture is an image"
expect_header cache-control "public, max-age=31536000, immutable" "captures are cached for good"
get /no-existe.js
expect_status 404 "a missing script answers 404, not index.html"
get /assets/i18n/no-existe.json
expect_status 404 "a missing JSON file answers 404, not index.html"

step "Unprivileged and read-only"
[[ "$(docker exec "$RUN_ID-app" id -u)" == 10001 ]] || fail "the server does not run as UID 10001"
pass "runs as UID 10001"
if docker exec "$RUN_ID-app" sh -c 'echo x > /srv/index.html' 2>/dev/null; then
    fail "the server can overwrite what it serves"
fi
pass "cannot overwrite the files it serves"

step "One origin for both URLs"
start mismo-origen DENTASOFT_URLS_API=https://dentasoft.test/api DENTASOFT_URLS_AUTH=https://dentasoft.test/auth \
    "DENTASOFT_S3_PUBLIC_ENDPOINT=$STORAGE_URL"
wait_healthy mismo-origen
get /
[[ "$(header content-security-policy)" == *"connect-src 'self' https://dentasoft.test;"* ]] ||
    fail "a shared origin is not listed once"
pass "a shared origin is listed once"

step "Refusals"
refuses "no variables" DENTASOFT_URLS_API ""
refuses "no Keycloak URL" DENTASOFT_URLS_AUTH "" "DENTASOFT_URLS_API=$API_URL"
refuses "plain http" DENTASOFT_URLS_API api-en-claro.test \
    DENTASOFT_URLS_API=http://api-en-claro.test "DENTASOFT_URLS_AUTH=$AUTH_URL"
refuses "a query string" DENTASOFT_URLS_AUTH auth-con-consulta.test \
    "DENTASOFT_URLS_API=$API_URL" "DENTASOFT_URLS_AUTH=https://auth-con-consulta.test/?a=1"
refuses "credentials" DENTASOFT_URLS_API usuario \
    "DENTASOFT_URLS_API=https://usuario:clave@api.dentasoft.test" "DENTASOFT_URLS_AUTH=$AUTH_URL"
refuses "a quote, which would break out of the JSON" DENTASOFT_URLS_API inyectado \
    'DENTASOFT_URLS_API=https://api.dentasoft.test/","inyectado":"1' "DENTASOFT_URLS_AUTH=$AUTH_URL"
refuses "a second CSP source" DENTASOFT_URLS_AUTH otro-origen.test \
    "DENTASOFT_URLS_API=$API_URL" "DENTASOFT_URLS_AUTH=https://auth.dentasoft.test https://otro-origen.test"
refuses "a line break" DENTASOFT_URLS_AUTH segunda-linea \
    "DENTASOFT_URLS_API=$API_URL" "DENTASOFT_URLS_AUTH=https://auth.dentasoft.test
segunda-linea"
refuses "an uppercase hostname" DENTASOFT_URLS_API MAYUSCULAS \
    DENTASOFT_URLS_API=https://MAYUSCULAS.test "DENTASOFT_URLS_AUTH=$AUTH_URL"
refuses "no document download URL" DENTASOFT_S3_PUBLIC_ENDPOINT "" \
    "DENTASOFT_URLS_API=$API_URL" "DENTASOFT_URLS_AUTH=$AUTH_URL"
refuses "a second CSP source for the documents" DENTASOFT_S3_PUBLIC_ENDPOINT otro-origen.test \
    "DENTASOFT_URLS_API=$API_URL" "DENTASOFT_URLS_AUTH=$AUTH_URL" \
    "DENTASOFT_S3_PUBLIC_ENDPOINT=https://s3.dentasoft.test https://otro-origen.test"
refuses "a wildcard for the documents" DENTASOFT_S3_PUBLIC_ENDPOINT "" \
    "DENTASOFT_URLS_API=$API_URL" "DENTASOFT_URLS_AUTH=$AUTH_URL" "DENTASOFT_S3_PUBLIC_ENDPOINT=https://*.dentasoft.test"

printf '\n%d checks passed.\n' "$PASSED"
