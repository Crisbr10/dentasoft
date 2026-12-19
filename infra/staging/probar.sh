#!/usr/bin/env bash
# shellcheck disable=SC2016  # the jq filters below are literal: their $variables are jq's, not the shell's
#
# Tests the scripts and the Compose file of the test environment (M03-T02) for real, in a disposable Ubuntu 24.04
# container that talks to the Docker daemon of the machine. It never starts the environment: desplegar.sh only runs
# with --dry-run, except a copy of it that downloads the antivirus signatures into a project of its own, so no
# container, network or volume of the environment is created. What the test itself creates (the container, one
# container that holds port 443, one network and that project) is removed at the end.
#
# It checks that:
#   - generar-env.sh writes the file with mode 600 and random secrets, never shows a value, changes nothing on a
#     second run, only adds what is missing, and refuses root, a path Git does not ignore, plain http, a public
#     address and a file other users can read;
#   - generar-env.sh adds the keys of the encrypted fields of patients to a file that lacks them, and only them, never
#     replaces one, takes the newest version as the active one, and refuses a file that lost one of the two keys;
#   - generar-env.sh adds the master key of SeaweedFS to a file that lacks it, and only it, and never replaces it;
#   - generar-env.sh asks for the URL of the downloads on a file that lacks it, and adds only it;
#   - the image of the proxy starts read-only, with no capabilities, and answers its health endpoint;
#   - the relay of downloads (storage-relay, M05-T03), with the limits of the Compose file, lets through to SeaweedFS
#     only a GET of one document, or of the clean copy of a clinic's logo (M05-T06, never the file as uploaded), with
#     the signed query string, never a list of the bucket, a PUT, a HEAD, an unsigned
#     GET, another bucket, another S3 operation, a parameter twice or a URL of more than 5 minutes; and neither it
#     nor the proxy writes the signature of a URL in their logs;
#   - clamd, with the limits of the Compose file and the clamd.conf of the environment, scans four PDFs of 20 MiB
#     with compressed content at once, and finds every one clean, none left unchecked;
#   - the Compose configuration publishes only the proxy (and Keycloak's console on 127.0.0.1), never port 9000,
#     gives every service a memory limit and a restart policy, pins every image, keeps PostgreSQL, Redis and
#     SeaweedFS on internal networks, keeps the proxy off SeaweedFS's network and gives storage-relay the limits of
#     the proxy, and runs the backend with `prod,staging` behind the proxy's fixed address;
#   - desplegar.sh --firmas-antivirus, run from a terminal, downloads the signatures once, checks the three databases
#     in the volume and ends on its own, well before its time limit;
#   - desplegar.sh never runs for real while another deployment holds the lock of the environment, unless that
#     deployment launched it, and a dry run takes no lock;
#   - desplegar.sh --dry-run accepts a correct setup without creating anything or showing a secret, says that a real
#     run downloads the antivirus signatures first when there are none, and reports a
#     file with the wrong mode, an image that is not pinned, an address that is not the server's, a missing
#     variable, a subnet in use and a container of another project holding port 443, which it never stops.
#
# It needs Docker and Internet access (apt, and the image that holds the port).
#
# Usage, from the repository root:
#   bash infra/staging/probar.sh
set -euo pipefail
# Git Bash on Windows would turn the container paths of docker commands into Windows paths.
export MSYS_NO_PATHCONV=1

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
readonly IMAGE=dentasoft-staging-prueba
readonly ADMIN=operador
readonly WORK=/home/$ADMIN/dentasoft
readonly PROJECT=dentasoft-staging
readonly PINNED_APP=registry.dentasoft.test/dentasoft/dentasoft-backend:0123456789abcdef0123456789abcdef01234567
readonly PINNED_WEB=registry.dentasoft.test/dentasoft/dentasoft-frontend:89abcdef0123456789abcdef0123456789abcdef
# A download URL as the backend signs it (S3DocumentStorage), with an invented key and signature: the relay checks its
# shape, never the signature, which is SeaweedFS's to check.
readonly SIGNATURE=5d41402abc4b2a76b9719d911017c5925d41402abc4b2a76b9719d911017c592
readonly SIGNED_OBJECT=/documentos/0193a000-0000-7000-8000-000000000001/patients/0193a000-0000-7000-8000-000000000002/0193a000-0000-7000-8000-000000000003
readonly SIGNED_QUERY="response-content-disposition=attachment%3B%20filename%3D%22radiografia-2026-12-07.pdf%22\
&response-content-type=application%2Fpdf&X-Amz-Algorithm=AWS4-HMAC-SHA256&X-Amz-Date=20261211T080946Z\
&X-Amz-SignedHeaders=host&X-Amz-Credential=AKIDPRUEBA%2F20261211%2Feu-west-1%2Fs3%2Faws4_request&X-Amz-Expires=120\
&X-Amz-Signature=$SIGNATURE"
# The clean copy of a clinic's logo as the backend signs it (ClinicLogoRecords, M05-T06): inline, image/png, logo.png.
readonly LOGO_OBJECT=/documentos/0193a000-0000-7000-8000-000000000001/logo/0193a000-0000-7000-8000-000000000004
readonly LOGO_QUERY="response-content-disposition=inline%3B%20filename%3D%22logo.png%22\
&response-content-type=image%2Fpng&X-Amz-Algorithm=AWS4-HMAC-SHA256&X-Amz-Date=20261211T080946Z\
&X-Amz-SignedHeaders=host&X-Amz-Credential=AKIDPRUEBA%2F20261211%2Feu-west-1%2Fs3%2Faws4_request&X-Amz-Expires=120\
&X-Amz-Signature=$SIGNATURE"

PASSED=0
SKIPPED=0
OUTPUT=""
CODE=0

step() { printf '\n--- %s\n' "$*"; }
pass() {
    PASSED=$((PASSED + 1))
    echo "  pass  $*"
}
skip() {
    SKIPPED=$((SKIPPED + 1))
    echo "  SKIP  $*"
}
fail() {
    echo "  FAIL  $*" >&2
    if [[ -n "$OUTPUT" ]]; then
        echo "  last output of the script:" >&2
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

# ---------------------------------------------------------------------------------------------------------------
# Outside: builds the test image and runs this same script inside it.
# ---------------------------------------------------------------------------------------------------------------
if [[ "${1:-}" != --dentro && "${1:-}" != --dentro-usuario ]]; then
    RUN_ID="staging-prueba-$$"
    readonly RUN_ID
    # A Windows path for Docker Desktop when the test runs from Git Bash.
    REPO=$(cd "$HERE/../.." && { pwd -W 2>/dev/null || pwd; })
    # shellcheck disable=SC2317,SC2329  # invoked by the trap (older ShellCheck reports it as SC2317)
    cleanup() {
        docker ps -aq --filter "name=$RUN_ID" | xargs -r docker rm -f >/dev/null 2>&1 || true
        docker network rm "$RUN_ID-red" >/dev/null 2>&1 || true
        docker volume rm "$RUN_ID-firmas" >/dev/null 2>&1 || true
        # What the download of the signatures creates, if the test stopped before removing it.
        docker ps -aq --filter "label=com.docker.compose.project=$RUN_ID-descarga" | xargs -r docker rm -f >/dev/null 2>&1 || true
        docker volume ls -q --filter "label=com.docker.compose.project=$RUN_ID-descarga" |
            xargs -r docker volume rm >/dev/null 2>&1 || true
        docker network ls -q --filter "label=com.docker.compose.project=$RUN_ID-descarga" |
            xargs -r docker network rm >/dev/null 2>&1 || true
        docker volume rm "$RUN_ID-freshclam-conf" >/dev/null 2>&1 || true
    }
    trap cleanup EXIT

    step "Test image"
    # Ubuntu 24.04 as on the server (GNU tools, mawk), by tag: the image is only used by this test. The Docker client
    # and the Compose plugin come from Docker's own image.
    docker build -q -t "$IMAGE" - >/dev/null <<'EOF'
FROM docker:28-cli AS docker
FROM ubuntu:24.04
RUN apt-get update \
    && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
        openssl git jq iproute2 ca-certificates curl python3 \
    && rm -rf /var/lib/apt/lists/*
COPY --from=docker /usr/local/bin/docker /usr/local/bin/docker
COPY --from=docker /usr/local/libexec/docker/cli-plugins/docker-compose /usr/local/libexec/docker/cli-plugins/docker-compose
EOF
    pass "image built"

    # The rest of the test only reads the configuration of the proxy. This starts its image for real, with the
    # limits compose.staging.yml gives it and the Caddyfile of the environment, and asks its health endpoint. The
    # stock binary carries a file capability (cap_net_bind_service, permitted only): it must still start with none.
    CADDY_IMAGE=$(sed -n 's/^CADDY_IMAGE=//p' "$HERE/imagenes.env")
    step "The proxy starts with the limits of the Compose file"
    docker run -d --name "$RUN_ID-proxy" --read-only --cap-drop ALL --security-opt no-new-privileges:true \
        --memory 64m --tmpfs /config:size=1m --tmpfs /data:size=8m \
        -e DENTASOFT_URLS_APP=https://app.dentasoft.test -e DENTASOFT_URLS_API=https://api.dentasoft.test \
        -e DENTASOFT_URLS_AUTH=https://auth.dentasoft.test --add-host auth.dentasoft.test:127.0.0.1 \
        -e DENTASOFT_S3_PUBLIC_ENDPOINT=https://s3.dentasoft.test --add-host s3.dentasoft.test:127.0.0.1 \
        --add-host api.dentasoft.test:127.0.0.1 \
        -v "$REPO/infra/staging/Caddyfile:/etc/caddy/Caddyfile:ro" \
        "$CADDY_IMAGE" >/dev/null
    for _ in $(seq 1 30); do
        ! docker exec "$RUN_ID-proxy" wget -q -O /dev/null http://127.0.0.1:8081/healthz 2>/dev/null || break
        [[ "$(docker inspect --format '{{.State.Running}}' "$RUN_ID-proxy")" == true ]] || break
        sleep 1
    done
    docker exec "$RUN_ID-proxy" wget -q -O /dev/null http://127.0.0.1:8081/healthz 2>/dev/null || {
        OUTPUT=$(docker logs "$RUN_ID-proxy" 2>&1 | tail -n 20)
        fail "the proxy does not start, or does not answer its health endpoint"
    }
    pass "read-only, with no capabilities and no new privileges, it starts and answers its health endpoint"

    # Which paths of Keycloak's site the proxy lets through, asked from inside the container. Keycloak is not
    # there: a path the proxy forwards answers 502, and one it keeps to itself answers 404.
    # proxy_status <path>: the status code of the answer.
    proxy_status() {
        { docker exec "$RUN_ID-proxy" wget -S --no-check-certificate -O /dev/null \
            "https://auth.dentasoft.test:8443$1" 2>&1 || true; } |
            sed -n -E 's#^ *HTTP/[0-9.]+ ([0-9]+).*#\1#p' | head -n 1
    }
    # The certificate is issued a moment after the start.
    for _ in $(seq 1 15); do
        [[ -z "$(proxy_status /admin/)" ]] || break
        sleep 1
    done
    for path in /admin/ /admin/master/console/ /admin/realms/dentasoft/users /health /health/ready /metrics /; do
        [[ "$(proxy_status "$path")" == 404 ]] || fail "the proxy does not answer 404 to $path of Keycloak's site"
    done
    pass "Keycloak's console, its administration API, /health and /metrics answer 404 at the proxy"
    for path in /realms/dentasoft/protocol/openid-connect/certs /resources/x; do
        [[ "$(proxy_status "$path")" == 502 ]] || fail "the proxy does not forward $path to Keycloak"
    done
    pass "only /realms/ and /resources/ are forwarded to Keycloak"

    # The API's site, without the backend behind it: a body the proxy lets through answers 502, and one it refuses
    # 413. The name of a document travels in X-File-Name (M05-T02): Caddy's error logs carry the request's headers,
    # and that one must never reach them.
    # api_status <bytes>: the status code of a POST of that many bytes, sent from inside the proxy's network.
    api_status() {
        head -c "$1" /dev/zero | docker run --rm -i --network "container:$RUN_ID-proxy" "$IMAGE" \
            curl -sk -o /dev/null -w '%{http_code}' --resolve api.dentasoft.test:8443:127.0.0.1 \
            -H 'x-file-name: radiografia_Quelonia_Inventada.jpg' --data-binary @- \
            https://api.dentasoft.test:8443/api/v1/clinic/patients/x/documents || true
    }
    [[ "$(api_status 20971520)" == 502 ]] || fail "the proxy does not let a body of 20 MiB through to the API"
    [[ "$(api_status 20971521)" == 413 ]] || fail "the proxy lets a body of more than 20 MiB through to the API"
    pass "the API takes bodies up to 20 MiB, the size of a document, and no more"
    # A download, without storage-relay behind the proxy: 502, and an error logged with the request's URI.
    [[ "$(docker run --rm --network "container:$RUN_ID-proxy" "$IMAGE" curl -sk -o /dev/null -w '%{http_code}' \
        --resolve s3.dentasoft.test:8443:127.0.0.1 "https://s3.dentasoft.test:8443$SIGNED_OBJECT?$SIGNED_QUERY" ||
        true)" == 502 ]] || fail "the proxy does not forward the downloads' site to storage-relay"
    pass "the downloads' site is forwarded to storage-relay"
    PROXY_LOG=$(docker logs "$RUN_ID-proxy" 2>&1)
    [[ "$PROXY_LOG" == *http.log.error* ]] || fail "the proxy logged no error for a request the backend did not answer"
    [[ "$PROXY_LOG" != *Quelonia* ]] || fail "the proxy logs the header X-File-Name, with the name of a document"
    pass "the proxy's error logs leave out X-File-Name"
    [[ "$PROXY_LOG" == *X-Amz-Date* ]] || fail "the proxy logged no error for the download"
    [[ "$PROXY_LOG" != *"$SIGNATURE"* && "$PROXY_LOG" != *AKIDPRUEBA* ]] ||
        fail "the proxy logs the signature or the credential of a download URL"
    pass "the proxy's error logs leave out the signature and the credential of a download URL"
    docker rm -f "$RUN_ID-proxy" >/dev/null

    # storage-relay, with the limits compose.staging.yml gives it, in front of a stand-in for SeaweedFS that answers
    # "upstream" to whatever reaches it, with user metadata as an object could carry: a request the relay refuses
    # answers 404 and never shows that body.
    step "storage-relay lets through only a signed download of one document"
    docker network create --internal "$RUN_ID-red" >/dev/null
    docker run -d --name "$RUN_ID-seaweedfs" --network "$RUN_ID-red" --network-alias seaweedfs --read-only \
        --cap-drop ALL --tmpfs /data:size=1m --tmpfs /config:size=1m "$CADDY_IMAGE" \
        caddy respond --listen :8333 --body upstream --header "X-Amz-Meta-Original-Name: inventado.pdf" >/dev/null
    docker run -d --name "$RUN_ID-relay" --network "$RUN_ID-red" --read-only --cap-drop ALL \
        --security-opt no-new-privileges:true --memory 32m --tmpfs /data:size=1m -e DENTASOFT_S3_BUCKET=documentos \
        -v "$REPO/infra/staging/Caddyfile.almacenamiento:/etc/caddy/Caddyfile:ro" "$CADDY_IMAGE" >/dev/null
    for _ in $(seq 1 30); do
        ! docker exec "$RUN_ID-relay" wget -q -O /dev/null http://127.0.0.1:8081/healthz 2>/dev/null || break
        [[ "$(docker inspect --format '{{.State.Running}}' "$RUN_ID-relay")" == true ]] || break
        sleep 1
    done
    docker exec "$RUN_ID-relay" wget -q -O /dev/null http://127.0.0.1:8081/healthz 2>/dev/null || {
        OUTPUT=$(docker logs "$RUN_ID-relay" 2>&1 | tail -n 20)
        fail "storage-relay does not start, or does not answer its health endpoint"
    }
    relay_logs=$(docker logs "$RUN_ID-relay" 2>&1)
    ! grep -q -E '"level":"error"' <<<"$relay_logs" || {
        OUTPUT=$(docker logs "$RUN_ID-relay" 2>&1 | tail -n 20)
        fail "storage-relay logs errors when it starts: it lacks a writable path"
    }
    pass "read-only, with no capabilities, only /data writable and 32 MiB, it starts without errors"
    # relay <method> <path and query>: "<status> <body>", sent from the relay's network as SeaweedFS would be reached.
    relay() {
        local head=()
        [[ "$1" != HEAD ]] || head=(-I)
        docker run --rm --network "$RUN_ID-red" "$IMAGE" curl -s -m 5 --path-as-is "${head[@]}" -X "$1" \
            -w ' %{http_code}' "http://$RUN_ID-relay:8080$2" | tail -c 20 || true
    }
    [[ "$(relay GET "$SIGNED_OBJECT?$SIGNED_QUERY")" == "upstream 200" ]] ||
        fail "storage-relay does not let a signed download through"
    [[ "$(relay GET "$SIGNED_OBJECT?${SIGNED_QUERY/application%2Fpdf/image%2Fjpeg}")" == "upstream 200" ]] ||
        fail "storage-relay does not let the signed download of an image through"
    [[ "$(relay GET "$SIGNED_OBJECT?${SIGNED_QUERY/attachment/inline}")" == "upstream 200" ]] ||
        fail "storage-relay does not let a signed download to be shown (inline) through"
    [[ "$(relay GET "$LOGO_OBJECT?$LOGO_QUERY")" == "upstream 200" ]] ||
        fail "storage-relay does not let the signed clean copy of a logo through"
    pass "a GET of one document, or of a logo's clean copy, with the signed query string reaches SeaweedFS"
    refused() {
        local answer
        answer=$(relay "$2" "$3")
        [[ "$answer" == *404 && "$answer" != *upstream* ]] || fail "storage-relay lets through $1 (answer: $answer)"
    }
    refused "a list of the bucket (ListObjectsV2)" GET "/documentos/?list-type=2"
    refused "a list of the bucket" GET "/documentos"
    refused "a list of buckets" GET "/"
    refused "a PUT" PUT "$SIGNED_OBJECT?$SIGNED_QUERY"
    refused "a DELETE" DELETE "$SIGNED_OBJECT?$SIGNED_QUERY"
    refused "a POST" POST "$SIGNED_OBJECT?$SIGNED_QUERY"
    refused "a HEAD" HEAD "$SIGNED_OBJECT?$SIGNED_QUERY"
    refused "a GET without a signature" GET "$SIGNED_OBJECT"
    refused "a GET with the query string but no signature" GET "$SIGNED_OBJECT?${SIGNED_QUERY%&X-Amz-Signature=*}"
    refused "another S3 operation on the key (?acl)" GET "$SIGNED_OBJECT?acl&$SIGNED_QUERY"
    refused "another S3 operation on the key (?tagging)" GET "$SIGNED_OBJECT?$SIGNED_QUERY&tagging"
    refused "two signatures" GET "$SIGNED_OBJECT?$SIGNED_QUERY&X-Amz-Signature=$SIGNATURE"
    refused "two dispositions" GET "$SIGNED_OBJECT?response-content-disposition=inline&$SIGNED_QUERY"
    refused "a parameter more" GET "$SIGNED_OBJECT?$SIGNED_QUERY&x-id=GetObject"
    refused "a URL of more than 5 minutes" GET "$SIGNED_OBJECT?${SIGNED_QUERY/X-Amz-Expires=120/X-Amz-Expires=301}"
    refused "another response type" GET "$SIGNED_OBJECT?${SIGNED_QUERY/application%2Fpdf/text%2Fhtml}"
    refused "another bucket" GET "${SIGNED_OBJECT/\/documentos\//\/otro\/}?$SIGNED_QUERY"
    refused "a key outside the documents of patients" GET "${SIGNED_OBJECT/patients/other}?$SIGNED_QUERY"
    refused "a path with .." GET "${SIGNED_OBJECT/patients/patients\/..\/patients}?$SIGNED_QUERY"
    refused "an encoded path" GET "${SIGNED_OBJECT/patients/%70atients}?$SIGNED_QUERY"
    refused "the logo as uploaded, never checked (logo-uploads)" GET "${LOGO_OBJECT/\/logo\//\/logo-uploads\/}?$LOGO_QUERY"
    refused "a logo as a download (attachment)" GET "$LOGO_OBJECT?${LOGO_QUERY/inline/attachment}"
    refused "a logo of another type" GET "$LOGO_OBJECT?${LOGO_QUERY/image%2Fpng/image%2Fjpeg}"
    refused "a logo with another name" GET "$LOGO_OBJECT?${LOGO_QUERY/logo.png/logoxpng}"
    refused "a logo with a segment more" GET "${LOGO_OBJECT/\/logo\//\/logo\/extra\/}?$LOGO_QUERY"
    refused "a logo without its id" GET "${LOGO_OBJECT%/*}/?$LOGO_QUERY"
    refused "a document's query string on the logo's key" GET "$LOGO_OBJECT?$SIGNED_QUERY"
    # The opposite is not refused, and must not be: inline, image/png and a neutral name are also a valid
    # download of a document (an image shown in the viewer), so the logo's query string on a document's key
    # reaches SeaweedFS. What protects a document there is its signature, which the backend gives only to a
    # member allowed to see it; the relay only keeps out what the backend never signs.
    pass "everything else answers 404 and never reaches SeaweedFS"
    [[ "$(docker run --rm --network "$RUN_ID-red" "$IMAGE" curl -s -D - -o /dev/null \
        "http://$RUN_ID-relay:8080$SIGNED_OBJECT?${SIGNED_QUERY/application%2Fpdf/image%2Fjpeg}" | tr -d '\r' |
        grep -c -i -E "^(referrer-policy: no-referrer|x-content-type-options: nosniff|cache-control: private, no-store|content-security-policy: default-src 'none'; style-src 'unsafe-inline'; sandbox)$")" == 4 ]] ||
        fail "the download of an image lacks Referrer-Policy, nosniff, no-store or its Content-Security-Policy"
    pass "a download carries Referrer-Policy: no-referrer, nosniff and no-store, and an image a closed CSP"
    # The stand-in sends the metadata, and a download that answers 200 through the relay no longer carries it.
    headers=$(docker run --rm --network "$RUN_ID-red" "$IMAGE" curl -s -D - -o /dev/null \
        "http://seaweedfs:8333$SIGNED_OBJECT" | tr -d '\r')
    grep -q -i '^x-amz-meta-original-name:' <<<"$headers" ||
        fail "the stand-in for SeaweedFS does not send the user metadata of the object"
    headers=$(docker run --rm --network "$RUN_ID-red" "$IMAGE" curl -s -D - -o /dev/null \
        "http://$RUN_ID-relay:8080$SIGNED_OBJECT?$SIGNED_QUERY" | tr -d '\r')
    [[ "$headers" == "HTTP/1.1 200 "* ]] || fail "a signed download does not answer 200 through storage-relay"
    ! grep -q -i '^x-amz-meta-' <<<"$headers" || fail "a download carries the user metadata of the object"
    pass "a download leaves out the user metadata of the object"
    # SeaweedFS stops answering: the relay logs an error, with the URI but without the signature or the credential.
    docker stop "$RUN_ID-seaweedfs" >/dev/null
    relay GET "$SIGNED_OBJECT?$SIGNED_QUERY" >/dev/null
    RELAY_LOG=$(docker logs "$RUN_ID-relay" 2>&1)
    [[ "$RELAY_LOG" == *http.log.error*X-Amz-Date* ]] || fail "storage-relay logged no error for a download SeaweedFS did not answer"
    [[ "$RELAY_LOG" != *"$SIGNATURE"* && "$RELAY_LOG" != *AKIDPRUEBA* ]] ||
        fail "storage-relay logs the signature or the credential of a download URL"
    pass "storage-relay's error logs leave out the signature and the credential of a download URL"
    docker rm -f "$RUN_ID-relay" "$RUN_ID-seaweedfs" >/dev/null
    docker network rm "$RUN_ID-red" >/dev/null

    # clamd keeps each document and what it unpacks from it in its tmpfs, which counts in its memory limit. This
    # starts it as compose.staging.yml does, with the clamd.conf of the environment and a one-line signature file
    # instead of the 200 MB of the mirrors: the signatures do not change how much it unpacks. Four scans at once, the
    # MaxThreads of clamd.conf, of a PDF of 20 MiB whose content is compressed: each must answer OK, not an error or
    # Heuristics.Limits.Exceeded, which the backend would turn into SCAN_FAILED. And clamd must not run out of space:
    # when it does, it skips what it could not unpack and still answers OK (seen with 128 MiB), so its log is read too.
    step "clamd scans large documents with the limits of the Compose file"
    CLAMAV=$(sed -n 's/^CLAMAV_IMAGE=//p' "$HERE/imagenes.env" | tail -n 1)
    docker volume create "$RUN_ID-firmas" >/dev/null
    # The MD5 and size of the EICAR test file, not the file itself.
    docker run --rm -v "$RUN_ID-firmas:/firmas" --entrypoint sh "$CLAMAV" -c \
        'echo "44d88612fea8a8f36de82e1278abb02f:68:Dentasoft.Test.EICAR" >/firmas/prueba.hdb && chown -R clamav:clamav /firmas'
    docker run -d --name "$RUN_ID-clamd" --read-only --cap-drop ALL --cap-add SETUID --cap-add SETGID \
        --security-opt no-new-privileges:true --memory 2g --tmpfs /tmp:size=512m --tmpfs /run:size=1m \
        -v "$RUN_ID-firmas:/var/lib/clamav:ro" -v "$REPO/infra/staging/clamav/clamd.conf:/etc/clamav/clamd.conf:ro" \
        --entrypoint /sbin/tini "$CLAMAV" -- clamd >/dev/null
    SCANS=$(docker run --rm -i --network "container:$RUN_ID-clamd" "$IMAGE" python3 - <<'PY' 2>&1
import os, socket, struct, threading, time, zlib

# A PDF of a little under 20 MiB whose content unpacks to 72 MB, as much as fits in MaxScanSize with the PDF itself:
# three embedded files of 24 MB, one of random bytes and two that compress well.
streams = [zlib.compress(os.urandom(19_400_000) + bytes(4_600_000), 6)] + [zlib.compress(bytes(24_000_000), 6)] * 2
objects = [b"1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
           b"2 0 obj\n<< /Type /Pages /Kids [] /Count 0 >>\nendobj\n"]
for number, data in enumerate(streams, start=3):
    objects.append(str(number).encode() + b" 0 obj\n<< /Type /EmbeddedFile /Filter /FlateDecode /Length "
                   + str(len(data)).encode() + b" >>\nstream\n" + data + b"\nendstream\nendobj\n")
pdf = b"%PDF-1.7\n" + b"".join(objects) + b"trailer\n<< /Root 1 0 R >>\n%%EOF\n"
assert len(pdf) <= 20 * 1024 * 1024, len(pdf)

def talk(command, payload=None):
    with socket.create_connection(("127.0.0.1", 3310), timeout=120) as s:
        s.sendall(command)
        if payload is not None:
            for i in range(0, len(payload), 65536):
                chunk = payload[i:i + 65536]
                s.sendall(struct.pack(">I", len(chunk)) + chunk)
            s.sendall(struct.pack(">I", 0))
        reply = b""
        while not reply.endswith(b"\0"):
            part = s.recv(1024)
            if not part:
                break
            reply += part
        return reply.rstrip(b"\0").decode()

for _ in range(120):
    try:
        if talk(b"zPING\0") == "PONG":
            break
    except OSError:
        pass
    time.sleep(1)
else:
    raise SystemExit("clamd did not start")

replies = []
def scan():
    try:
        replies.append(talk(b"zINSTREAM\0", pdf))
    except OSError as error:
        replies.append(type(error).__name__)
threads = [threading.Thread(target=scan) for _ in range(4)]
for thread in threads:
    thread.start()
for thread in threads:
    thread.join()
print(len(pdf), *replies, sep="\n")
PY
) || true
    if [[ "$(printf '%s\n' "$SCANS" | grep -c -x 'stream: OK')" -ne 4 ]]; then
        OUTPUT="$SCANS"$'\n'$(docker logs "$RUN_ID-clamd" 2>&1 | tail -n 20)
        fail "clamd does not find four PDFs of 20 MiB clean at once with the limits of the Compose file"
    fi
    pass "four PDFs of $(printf '%s\n' "$SCANS" | head -n 1) bytes with compressed content, at once: all clean"
    CLAMD_LOG=$(docker logs "$RUN_ID-clamd" 2>&1)
    # An empty log would prove nothing: clamd must be logging where this test reads.
    [[ -n "$CLAMD_LOG" ]] || fail "clamd logs nothing to its output: its write errors could not be seen"
    if grep -q -i -e 'no space left' -e 'write error' -e 'temporary file' <<<"$CLAMD_LOG"; then
        OUTPUT=$(tail -n 20 <<<"$CLAMD_LOG")
        fail "clamd ran out of temporary space: it answered OK without unpacking everything"
    fi
    pass "clamd unpacked all of it: no write error in its temporary space"
    docker rm -f "$RUN_ID-clamd" >/dev/null
    docker volume rm "$RUN_ID-firmas" >/dev/null

    # Host network: the scripts look at the addresses and ports of the machine that runs Docker.
    docker run --rm --name "$RUN_ID" --network host \
        -v /var/run/docker.sock:/var/run/docker.sock -v "$REPO:/repo:ro" \
        -e "RUN_ID=$RUN_ID" -e "CI=${CI:-}" -e "OUTER_PASSED=$PASSED" "$IMAGE" \
        bash /repo/infra/staging/probar.sh --dentro
    exit 0
fi

readonly GENERAR="$WORK/infra/staging/generar-env.sh"
readonly DESPLEGAR="$WORK/infra/staging/desplegar.sh"
readonly ENV_FILE="$WORK/infra/.env.staging"
readonly GENERAR_ARGS=(--url-app https://app.dentasoft.test --url-api https://api.dentasoft.test
    --url-auth https://auth.dentasoft.test --url-almacenamiento https://s3.dentasoft.test --remitente no-reply@dentasoft.test --smtp-host smtp.dentasoft.test)

# ---------------------------------------------------------------------------------------------------------------
# Inside, as root: a copy of infra/ with real permissions, an unprivileged administrator that can use Docker, and
# the refusals that need root. Then the rest of the test as that administrator.
# ---------------------------------------------------------------------------------------------------------------
if [[ "${1:-}" == --dentro ]]; then
    PASSED=${OUTER_PASSED:-0}
    step "Setup"
    SOCKET_GROUP=$(stat -c %g /var/run/docker.sock)
    useradd --create-home --shell /bin/bash "$ADMIN"
    # The administrator of the server is in the group docker: here, in whichever group owns the socket.
    if [[ "$SOCKET_GROUP" -eq 0 ]]; then
        usermod -aG root "$ADMIN"
    else
        groupadd --gid "$SOCKET_GROUP" docker-del-anfitrion 2>/dev/null || true
        usermod -aG "$SOCKET_GROUP" "$ADMIN"
    fi
    # Only what the environment uses: never a .env file of the machine that runs the test.
    mkdir -p "$WORK/infra"
    cp -r /repo/infra/compose.yml /repo/infra/compose.staging.yml /repo/infra/staging /repo/infra/postgres \
        /repo/infra/keycloak "$WORK/infra/"
    cp /repo/.gitignore "$WORK/.gitignore"
    cp /repo/infra/staging/probar.sh /usr/local/bin/probar-staging.sh
    chown -R "$ADMIN:" "/home/$ADMIN"
    runuser -u "$ADMIN" -- git -C "$WORK" init -q
    pass "copy of infra/ owned by the administrator"

    step "Root is refused"
    run bash "$GENERAR" "${GENERAR_ARGS[@]}" --direccion-red-local 192.168.50.10
    expect_refused "generar-env.sh as root" "without sudo"
    [[ ! -e "$ENV_FILE" ]] || fail "generar-env.sh as root wrote the file"
    run bash "$DESPLEGAR" --dry-run
    expect_refused "desplegar.sh as root" "without sudo"

    runuser -u "$ADMIN" -- env "RUN_ID=$RUN_ID" "CI=${CI:-}" "ROOT_PASSED=$PASSED" \
        bash /usr/local/bin/probar-staging.sh --dentro-usuario
    exit 0
fi

# ---------------------------------------------------------------------------------------------------------------
# Inside, as the administrator.
# ---------------------------------------------------------------------------------------------------------------
PASSED=${ROOT_PASSED:-0}
docker info >/dev/null 2>&1 || fail "the administrator of the test cannot reach the Docker daemon"

# An address of this machine in a private network, as the server's is in the home network.
BIND=$(ip -4 -o addr show | awk '{print $4}' | cut -d/ -f1 |
    grep -E '^(10\.|192\.168\.|172\.(1[6-9]|2[0-9]|3[01])\.)' | head -n 1)
[[ -n "$BIND" ]] || fail "this machine has no private IPv4 address to test with"

# value <variable>: its value in the generated file.
value() { sed -n -e "s/^$1=//p" "$ENV_FILE" | tail -n 1; }
generar() { run bash "$GENERAR" "${GENERAR_ARGS[@]}" --direccion-red-local "$BIND" "$@"; }
desplegar() { run bash "$DESPLEGAR" --backend "$PINNED_APP" --frontend "$PINNED_WEB" "$@"; }
readonly SECRET_NAMES=(POSTGRES_PASSWORD DENTASOFT_DB_OWNER_PASSWORD DENTASOFT_DB_APP_PASSWORD
    DENTASOFT_DB_PLATFORM_PASSWORD KEYCLOAK_DB_PASSWORD KC_BOOTSTRAP_ADMIN_PASSWORD
    DENTASOFT_KC_BACKEND_CLIENT_SECRET DENTASOFT_REDIS_PASSWORD DENTASOFT_RATE_LIMIT_KEY DENTASOFT_S3_ACCESS_KEY
    DENTASOFT_S3_SECRET_KEY DENTASOFT_S3_SSE_KEK DENTASOFT_CRYPTO_BLIND_INDEX_KEY DENTASOFT_CRYPTO_FIELD_KEYS
    DENTASOFT_ERASURE_RECORD_KEY DENTASOFT_KC_SMTP_PASSWORD)
# no_secret_in_output <what>: the last output shows no value of a secret of the file.
no_secret_in_output() {
    local name secret
    for name in "${SECRET_NAMES[@]}"; do
        secret=$(value "$name")
        [[ -z "$secret" || "$OUTPUT" != *"$secret"* ]] || fail "$1: the output shows the value of $name"
    done
    pass "$1"
}
# value_of_image <variable>: an image pinned in imagenes.env.
value_of_image() { sed -n "s/^$1=//p" "$WORK/infra/staging/imagenes.env" | tail -n 1; }
# Removes what the download of the signatures created: its project and the volume of freshclam's configuration.
remove_signatures_project() {
    local project="$RUN_ID-descarga"
    docker ps -aq --filter "label=com.docker.compose.project=$project" | xargs -r docker rm -f >/dev/null
    docker volume ls -q --filter "label=com.docker.compose.project=$project" | xargs -r docker volume rm >/dev/null
    docker network ls -q --filter "label=com.docker.compose.project=$project" | xargs -r docker network rm >/dev/null
    docker volume rm "$RUN_ID-freshclam-conf" >/dev/null
}
environment_objects() {
    {
        docker ps -aq --filter "label=com.docker.compose.project=$PROJECT"
        docker network ls -q --filter "label=com.docker.compose.project=$PROJECT"
        docker volume ls -q --filter "label=com.docker.compose.project=$PROJECT"
    } | wc -l
}

step "generar-env.sh refuses what it must, writing nothing"
run bash "$GENERAR" --url-app https://app.dentasoft.test
expect_refused "a missing option" "--url-api is required"
generar --url-api http://api.dentasoft.test
expect_refused "plain http" "--url-api must be an https URL"
generar --url-auth https://app.dentasoft.test
expect_refused "two URLs with the same hostname" "four different hostnames"
generar --url-almacenamiento https://api.dentasoft.test
expect_refused "the downloads on the API's hostname" "four different hostnames"
generar --url-almacenamiento http://s3.dentasoft.test
expect_refused "plain http for the downloads" "--url-almacenamiento must be an https URL"
run bash "$GENERAR" "${GENERAR_ARGS[@]}" --direccion-red-local 203.0.113.10
expect_refused "a public address for the proxy" "must be a private IPv4 address"
run bash "$GENERAR" "${GENERAR_ARGS[@]}" --direccion-red-local 0.0.0.0
expect_refused "every interface for the proxy" "must be a private IPv4 address"
generar --fichero "$WORK/infra/secretos.txt"
expect_refused "a path Git does not ignore" "is not ignored by Git"
generar --smtp-usuario resend </dev/null
expect_refused "an SMTP user with no way to ask for the password" "--smtp-clave-stdin"
generar --smtp-clave-stdin <<<"clave-smtp-de-prueba-no-es-real"
expect_refused "an SMTP password with no user to go with it" "needs --smtp-usuario"
generar --smtp-usuario resend --smtp-clave-stdin <<<"con espacio"
expect_refused "an SMTP password an env file cannot hold" "cannot hold as is"
[[ -z "$(find "$WORK/infra" -maxdepth 1 \( -name '.env*' -o -name 'secretos*' \))" ]] ||
    fail "a refused run left a file"
pass "none of the refused runs left a file"

step "generar-env.sh --dry-run"
generar --dry-run
expect_ok "--dry-run ends without error"
expect_output "--dry-run names the variables it would add" "would add  POSTGRES_PASSWORD"
expect_output "--dry-run says it wrote nothing" "nothing was written"
[[ ! -e "$ENV_FILE" ]] || fail "--dry-run wrote the file"
pass "--dry-run wrote nothing"

step "generar-env.sh writes the file"
generar --smtp-usuario resend --smtp-clave-stdin <<<"clave-smtp-de-prueba-no-es-real"
expect_ok "the file is written"
[[ "$(stat -c %a "$ENV_FILE")" == 600 ]] || fail "the file has mode $(stat -c %a "$ENV_FILE"), not 600"
pass "the file has mode 600"
[[ -z "$(find "$WORK/infra" -maxdepth 1 -name '.env.staging.*')" ]] || fail "a temporary file was left"
pass "no temporary file is left next to it"
no_secret_in_output "the output shows no secret, not even the SMTP password it was given"
[[ "$(value DENTASOFT_KC_SMTP_PASSWORD)" == clave-smtp-de-prueba-no-es-real ]] || fail "the SMTP password was not stored"
[[ "$(value DENTASOFT_KC_SMTP_AUTH)" == true && "$(value DENTASOFT_KC_SMTP_SSL)" == true &&
    "$(value DENTASOFT_KC_SMTP_PORT)" == 465 ]] || fail "the SMTP settings are not ssl on 465 with authentication"
pass "SMTP: the password from standard input, ssl on 465 by default"
SEEN=""
for name in "${SECRET_NAMES[@]}"; do
    [[ "$name" != DENTASOFT_KC_SMTP_PASSWORD ]] || continue
    # Checked below: it carries its key version.
    [[ "$name" != DENTASOFT_CRYPTO_FIELD_KEYS ]] || continue
    secret=$(value "$name")
    [[ "$secret" =~ ^[0-9a-f]{20,64}$ ]] || fail "$name is not a random hexadecimal value"
    [[ "$SEEN" != *"$secret"* ]] || fail "$name repeats the value of another secret"
    SEEN+="$secret "
done
pass "the ${#SECRET_NAMES[@]} secrets are set, random and all different"
[[ "$(value DENTASOFT_CRYPTO_FIELD_KEYS)" =~ ^1:[0-9a-f]{64}$ ]] || fail "DENTASOFT_CRYPTO_FIELD_KEYS is not 1:<64 hex>"
[[ "$SEEN" != *"$(value DENTASOFT_CRYPTO_FIELD_KEYS | cut -d: -f2)"* ]] ||
    fail "the key of the encrypted fields repeats another secret"
[[ "$(value DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY)" == 1 ]] || fail "the active key version is not 1"
pass "the key of the encrypted fields is version 1, random, and the active one"
expect_output "it reminds that the keys are in no backup" "in no backup of the database"
[[ "$(value STAGING_BIND_ADDRESS)" == "$BIND" ]] || fail "the address of the proxy was not stored"
pass "the address of the proxy is the one given"
git -C "$WORK" status --porcelain --untracked-files=all | grep -q -F '.env.staging' &&
    fail "Git sees the file as something to commit"
pass "Git ignores the file"

step "generar-env.sh is idempotent"
BEFORE=$(sha256sum "$ENV_FILE")
generar
expect_ok "a second run ends without error"
expect_output "a second run adds nothing" "Nothing to add"
[[ "$(sha256sum "$ENV_FILE")" == "$BEFORE" ]] || fail "a second run changed the file"
pass "a second run does not change the file"
run bash "$GENERAR"
expect_ok "with the file complete, no option is needed"
generar --url-app https://otra.dentasoft.test
expect_ok "an option that differs from the file is not an error"
expect_output "it warns that the stored value is kept" "is not changed"
[[ "$(sha256sum "$ENV_FILE")" == "$BEFORE" ]] || fail "an option changed a value already in the file"
pass "a value already in the file is never changed"
OLD_REDIS=$(value DENTASOFT_REDIS_PASSWORD)
OLD_DB=$(value DENTASOFT_DB_APP_PASSWORD)
sed -i '/^DENTASOFT_REDIS_PASSWORD=/d' "$ENV_FILE"
run bash "$GENERAR"
expect_ok "a missing variable is added"
expect_output "only the missing variable is added" "1 variable(s) added"
[[ -n "$(value DENTASOFT_REDIS_PASSWORD)" && "$(value DENTASOFT_REDIS_PASSWORD)" != "$OLD_REDIS" ]] ||
    fail "the missing secret was not generated again"
[[ "$(value DENTASOFT_DB_APP_PASSWORD)" == "$OLD_DB" ]] || fail "adding a variable changed another one"
[[ "$(stat -c %a "$ENV_FILE")" == 600 ]] || fail "the file lost mode 600"
pass "the other variables and the mode stay as they were"
chmod 644 "$ENV_FILE"
run bash "$GENERAR"
expect_refused "a file other users can read" "not 600"
chmod 600 "$ENV_FILE"

step "generar-env.sh adds the encryption keys to an existing file without touching anything else"
# The file of a server set up before M04-T01: every variable but the three keys.
cp -p "$ENV_FILE" "$ENV_FILE.completo"
sed -i '/^DENTASOFT_CRYPTO_/d' "$ENV_FILE"
BEFORE_LINES=$(cat "$ENV_FILE")
run bash "$GENERAR" --dry-run
expect_ok "--dry-run on a file without the keys"
expect_output "--dry-run names the key of the fields" "would add  DENTASOFT_CRYPTO_FIELD_KEYS"
expect_output "--dry-run names the active version" "would add  DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY"
expect_output "--dry-run names the key of the blind index" "would add  DENTASOFT_CRYPTO_BLIND_INDEX_KEY"
expect_output "--dry-run would add those three and nothing else" "3 variable(s) would be added"
[[ "$(cat "$ENV_FILE")" == "$BEFORE_LINES" ]] || fail "--dry-run changed the file"
pass "--dry-run left the file as it was"
run bash "$GENERAR"
expect_ok "the keys are added"
expect_output "exactly three variables are added" "3 variable(s) added"
no_secret_in_output "the output shows no key"
[[ "$(sed '/^DENTASOFT_CRYPTO_/d' "$ENV_FILE")" == "$BEFORE_LINES" ]] || fail "adding the keys changed another line"
pass "every other line is as it was, in the same order"
[[ "$(value DENTASOFT_CRYPTO_FIELD_KEYS)" =~ ^1:[0-9a-f]{64}$ && "$(value DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY)" == 1 &&
    "$(value DENTASOFT_CRYPTO_BLIND_INDEX_KEY)" =~ ^[0-9a-f]{64}$ ]] || fail "the keys added are not well formed"
[[ "$(value DENTASOFT_CRYPTO_FIELD_KEYS)" != "$(sed -n 's/^DENTASOFT_CRYPTO_FIELD_KEYS=//p' "$ENV_FILE.completo")" ]] ||
    fail "the new key of the fields repeats the one of another file"
pass "the keys added are new, well formed, and version 1 is the active one"
[[ "$(stat -c %a "$ENV_FILE")" == 600 ]] || fail "the file lost mode 600"
pass "the file keeps mode 600"

step "generar-env.sh never replaces an encryption key"
BEFORE=$(sha256sum "$ENV_FILE")
run bash "$GENERAR"
expect_output "with the keys in the file, nothing is added" "Nothing to add"
[[ "$(sha256sum "$ENV_FILE")" == "$BEFORE" ]] || fail "a run with the keys in the file changed it"
pass "a run with the keys in the file does not change it"
# After a rotation, the file has two versions; without the active one, it is the newest.
KEY_1=$(value DENTASOFT_CRYPTO_FIELD_KEYS)
sed -i -e "s/^DENTASOFT_CRYPTO_FIELD_KEYS=.*$/DENTASOFT_CRYPTO_FIELD_KEYS=$KEY_1,2:$(printf 'ab%.0s' {1..32})/" \
    -e '/^DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY=/d' "$ENV_FILE"
run bash "$GENERAR"
expect_output "only the active version is added" "1 variable(s) added"
[[ "$(value DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY)" == 2 ]] || fail "the active version is not the newest one"
[[ "$(value DENTASOFT_CRYPTO_FIELD_KEYS)" == "$KEY_1,2:$(printf 'ab%.0s' {1..32})" ]] || fail "the keys were changed"
pass "with two versions, the newest is the active one and both keys stay"
for lost in DENTASOFT_CRYPTO_BLIND_INDEX_KEY DENTASOFT_CRYPTO_FIELD_KEYS; do
    cp -p "$ENV_FILE.completo" "$ENV_FILE"
    sed -i "/^$lost=/d" "$ENV_FILE"
    BEFORE=$(sha256sum "$ENV_FILE")
    run bash "$GENERAR"
    expect_refused "a file that lost $lost" "restore that line from the password manager"
    [[ "$(sha256sum "$ENV_FILE")" == "$BEFORE" ]] || fail "the refused run changed the file"
done
pass "a file that lost one of the two keys is refused and left as it was"
cp -p "$ENV_FILE.completo" "$ENV_FILE"
rm -f "$ENV_FILE.completo"

step "generar-env.sh adds the master key of SeaweedFS to an existing file without touching anything else"
# The file of a server set up before M05-T01: every variable but the key (ADR 0032).
cp -p "$ENV_FILE" "$ENV_FILE.completo"
sed -i '/^DENTASOFT_S3_SSE_KEK=/d' "$ENV_FILE"
BEFORE_LINES=$(cat "$ENV_FILE")
run bash "$GENERAR" --dry-run
expect_ok "--dry-run on a file without the master key"
expect_output "--dry-run names the master key" "would add  DENTASOFT_S3_SSE_KEK"
expect_output "--dry-run would add it and nothing else" "1 variable(s) would be added"
[[ "$(cat "$ENV_FILE")" == "$BEFORE_LINES" ]] || fail "--dry-run changed the file"
pass "--dry-run left the file as it was"
run bash "$GENERAR"
expect_ok "the master key is added"
expect_output "exactly one variable is added" "1 variable(s) added"
expect_output "it reminds that the master key is in no backup" "the master key of the documents in SeaweedFS, is in no backup"
no_secret_in_output "the output shows no master key"
[[ "$(sed '/^DENTASOFT_S3_SSE_KEK=/d' "$ENV_FILE")" == "$BEFORE_LINES" ]] || fail "adding the master key changed another line"
pass "every other line is as it was, in the same order"
[[ "$(value DENTASOFT_S3_SSE_KEK)" =~ ^[0-9a-f]{64}$ ]] || fail "the master key added is not 64 hexadecimal digits"
[[ "$(value DENTASOFT_S3_SSE_KEK)" != "$(sed -n 's/^DENTASOFT_S3_SSE_KEK=//p' "$ENV_FILE.completo")" ]] ||
    fail "the new master key repeats the one of another file"
pass "the master key added is new and well formed"
BEFORE=$(sha256sum "$ENV_FILE")
run bash "$GENERAR"
expect_output "with the master key in the file, nothing is added" "Nothing to add"
[[ "$(sha256sum "$ENV_FILE")" == "$BEFORE" ]] || fail "a run with the master key in the file changed it"
pass "the master key is never replaced"
cp -p "$ENV_FILE.completo" "$ENV_FILE"
rm -f "$ENV_FILE.completo"

step "generar-env.sh adds the key of the destruction records to an existing file without touching anything else"
# The file of a server set up before M04-T08: every variable but the key (ADR 0039).
cp -p "$ENV_FILE" "$ENV_FILE.completo"
sed -i '/^DENTASOFT_ERASURE_RECORD_KEY=/d' "$ENV_FILE"
BEFORE_LINES=$(cat "$ENV_FILE")
run bash "$GENERAR"
expect_ok "the key of the records is added"
expect_output "exactly one variable is added" "1 variable(s) added"
expect_output "it reminds that the key of the records is in no backup" "the key that signs the destruction records"
no_secret_in_output "the output shows no key of the records"
[[ "$(sed '/^DENTASOFT_ERASURE_RECORD_KEY=/d' "$ENV_FILE")" == "$BEFORE_LINES" ]] || fail "adding the key changed another line"
pass "every other line is as it was, in the same order"
[[ "$(value DENTASOFT_ERASURE_RECORD_KEY)" =~ ^[0-9a-f]{64}$ ]] || fail "the key added is not 64 hexadecimal digits"
[[ "$(value DENTASOFT_ERASURE_RECORD_KEY)" != "$(sed -n 's/^DENTASOFT_ERASURE_RECORD_KEY=//p' "$ENV_FILE.completo")" ]] ||
    fail "the new key of the records repeats the one of another file"
pass "the key of the records added is new and well formed"
BEFORE=$(sha256sum "$ENV_FILE")
run bash "$GENERAR"
expect_output "with the key of the records in the file, nothing is added" "Nothing to add"
[[ "$(sha256sum "$ENV_FILE")" == "$BEFORE" ]] || fail "a run with the key of the records in the file changed it"
pass "the key of the records is never replaced"
cp -p "$ENV_FILE.completo" "$ENV_FILE"
rm -f "$ENV_FILE.completo"

step "generar-env.sh adds the URL of the downloads to an existing file, and only it"
# The file of a server set up before M05-T03: every variable but the public address of the storage.
cp -p "$ENV_FILE" "$ENV_FILE.completo"
sed -i '/^DENTASOFT_S3_PUBLIC_ENDPOINT=/d' "$ENV_FILE"
BEFORE_LINES=$(cat "$ENV_FILE")
run bash "$GENERAR"
expect_refused "a file without it, and no option" "--url-almacenamiento is required"
[[ "$(cat "$ENV_FILE")" == "$BEFORE_LINES" ]] || fail "the refused run changed the file"
run bash "$GENERAR" --url-almacenamiento https://s3.dentasoft.test
expect_ok "the URL of the downloads is added"
expect_output "exactly one variable is added" "1 variable(s) added"
[[ "$(sed '/^DENTASOFT_S3_PUBLIC_ENDPOINT=/d' "$ENV_FILE")" == "$BEFORE_LINES" ]] || fail "adding the URL changed another line"
[[ "$(value DENTASOFT_S3_PUBLIC_ENDPOINT)" == https://s3.dentasoft.test ]] || fail "the URL of the downloads was not stored"
pass "every other line is as it was, and the URL is the one given"
cp -p "$ENV_FILE.completo" "$ENV_FILE"
rm -f "$ENV_FILE.completo"

step "Compose configuration"
compose_config() {
    DENTASOFT_BACKEND_IMAGE=$PINNED_APP DENTASOFT_FRONTEND_IMAGE=$PINNED_WEB \
        docker compose --project-directory "$WORK/infra" --env-file "$WORK/infra/staging/imagenes.env" \
        --env-file "$ENV_FILE" -f "$WORK/infra/compose.yml" -f "$WORK/infra/compose.staging.yml" \
        config --format json
}
# Never printed: it holds every secret of the file.
CONFIG=$(compose_config) || fail "docker compose does not accept the configuration"
pass "docker compose accepts compose.yml with compose.staging.yml"
# has <what> <jq filter that must be true>
has() {
    [[ "$(printf '%s' "$CONFIG" | jq -r --arg bind "$BIND" "$2")" == true ]] || fail "$1"
    pass "$1"
}
has "the project is dentasoft-staging, apart from a local stack" '.name == "dentasoft-staging"'
has "the services are the eleven of the environment, without Mailpit" \
    '(.services | keys | sort) == ["app","clamav","freshclam","frontend","keycloak","postgres","proxy","redis","seaweedfs","seaweedfs-init","storage-relay"]'
has "no service of the environment depends on a profile" '[.services[].profiles // [] | length] | all(. == 0)'
has "only the proxy and Keycloak publish a port" \
    '[.services | to_entries[] | select(.value.ports != null) | .key] | sort == ["keycloak","proxy"]'
has "the proxy publishes 443 on the address of the home network and nothing else" \
    '.services.proxy.ports | length == 1 and .[0].host_ip == $bind and .[0].published == "443"'
has "Keycloak publishes only on 127.0.0.1" \
    '.services.keycloak.ports | length == 1 and .[0].host_ip == "127.0.0.1"'
has "no service publishes port 9000" \
    '[.services[].ports[]?.published] | index("9000") == null'
has "every service has a memory limit" \
    '[.services[] | .deploy.resources.limits.memory // "" | tonumber? // 0] | all(. > 0)'
has "every service restarts by itself" \
    '[.services[].restart] | all(. == "unless-stopped" or . == "on-failure:3")'
has "every image is pinned by a digest or by a commit, never latest" \
    '[.services[].image] | all(test("@sha256:[0-9a-f]{64}$") or test(":[0-9a-f]{40}$"))'
has "the networks data and storage have no route out" \
    '.networks.data.internal == true and .networks.storage.internal == true and (.networks.edge.internal // false) == false'
has "PostgreSQL and Redis are only on the network data" \
    '(.services.postgres.networks | keys) == ["data"] and (.services.redis.networks | keys) == ["data"]'
has "SeaweedFS and its setup are only on the network storage" \
    '(.services.seaweedfs.networks | keys) == ["storage"] and (.services["seaweedfs-init"].networks | keys) == ["storage"]'
has "the networks scan has no route out, and antivirus-egress has one" \
    '.networks.scan.internal == true and (.networks["antivirus-egress"].internal // false) == false'
has "clamd is only on the network scan, and only the backend reaches it" \
    '(.services.clamav.networks | keys) == ["scan"] and ([.services | to_entries[] | select(.value.networks | has("scan")) | .key] | sort) == ["app","clamav"]'
has "freshclam is alone on the network antivirus-egress" \
    '(.services.freshclam.networks | keys) == ["antivirus-egress"] and ([.services | to_entries[] | select(.value.networks | has("antivirus-egress")) | .key]) == ["freshclam"]'
has "clamd reads the signatures read-only and runs clamd alone, not the image's entrypoint" \
    '([.services.clamav.volumes[] | select(.target == "/var/lib/clamav") | .read_only] == [true]) and .services.clamav.entrypoint == ["/sbin/tini","--","clamd"]'
has "the backend sends documents to clamd" \
    '.services.app.environment.DENTASOFT_CLAMAV_HOST == "clamav"'
has "clamd and freshclam are read-only: clamd keeps only the capabilities to drop to its user, freshclam runs as it" \
    '.services.clamav.read_only == true and .services.clamav.cap_drop == ["ALL"] and (.services.clamav.cap_add | sort) == ["SETGID","SETUID"]
     and .services.freshclam.read_only == true and .services.freshclam.cap_drop == ["ALL"] and (.services.freshclam.cap_add // []) == []
     and .services.freshclam.user == "clamav" and .services.freshclam.entrypoint == ["/sbin/tini","--"]'
has "SeaweedFS receives the master key of its encryption at rest" \
    '.services.seaweedfs.environment.WEED_S3_SSE_KEK | test("^[0-9a-f]{64}$")'
has "only the backend and storage-relay reach SeaweedFS, never the proxy" \
    '[.services | to_entries[] | select(.value.networks | has("storage")) | .key] | sort == ["app","seaweedfs","seaweedfs-init","storage-relay"]'
has "Keycloak is on edge and data, the frontend only on edge, the proxy on edge and storage-relay" \
    '(.services.keycloak.networks | keys) == ["data","edge"] and (.services.frontend.networks | keys) == ["edge"] and (.services.proxy.networks | keys) == ["edge","storage-relay"]'
has "the network storage-relay has no route out and holds only the proxy and storage-relay" \
    '.networks["storage-relay"].internal == true and ([.services | to_entries[] | select(.value.networks | has("storage-relay")) | .key] | sort) == ["proxy","storage-relay"]'
has "storage-relay publishes nothing, is read-only with only /data writable, has no capabilities, no new privileges and 32 MiB" \
    '.services["storage-relay"] | .ports == null and .read_only == true and .tmpfs == ["/data:size=1m"] and .cap_drop == ["ALL"]
     and .security_opt == ["no-new-privileges:true"] and .deploy.resources.limits.memory == "33554432"'
has "storage-relay runs the image of the proxy with its own Caddyfile and the bucket of documents" \
    '.services["storage-relay"].image == .services.proxy.image and ([.services["storage-relay"].volumes[] | select(.target == "/etc/caddy/Caddyfile") | .source | endswith("Caddyfile.almacenamiento")] == [true])
     and .services["storage-relay"].environment.DENTASOFT_S3_BUCKET == .services.app.environment.DENTASOFT_S3_BUCKET'
has "the backend signs download URLs for the downloads' site of the proxy" \
    '.services.app.environment.DENTASOFT_S3_PUBLIC_ENDPOINT == "https://s3.dentasoft.test" and .services.proxy.environment.DENTASOFT_S3_PUBLIC_ENDPOINT == "https://s3.dentasoft.test"'
has "the backend runs with the profiles prod,staging, never local" \
    '.services.app.environment.SPRING_PROFILES_ACTIVE == "prod,staging"'
has "the proxy has a fixed address, the only one the backend and Keycloak trust" \
    '.services.proxy.networks.edge.ipv4_address as $proxy | $proxy != null and .services.app.environment.DENTASOFT_TRUSTED_PROXIES == $proxy and .services.keycloak.environment.KC_PROXY_TRUSTED_ADDRESSES == $proxy'
# Docker hands out the first free address of the range: a service that starts before the proxy would take the
# proxy's address if the range held it.
has "the addresses Docker hands out on edge never include the proxy's" \
    'def number: split(".") | map(tonumber) | .[0] * 16777216 + .[1] * 65536 + .[2] * 256 + .[3];
     (.networks.edge.ipam.config[0].ip_range | split("/")) as $range
     | ($range[0] | number) as $first
     | pow(2; 32 - ($range[1] | tonumber)) as $size
     | (.services.proxy.networks.edge.ipv4_address | number) as $proxy
     | $proxy < $first or $proxy >= $first + $size'
has "Keycloak runs in production mode and imports the realm" \
    '.services.keycloak.command == ["start","--import-realm"]'
has "Keycloak's hostname is the public URL and its console's the loopback port" \
    '.services.keycloak.environment.KC_HOSTNAME == "https://auth.dentasoft.test" and (.services.keycloak.environment.KC_HOSTNAME_ADMIN | test("^http://127\\.0\\.0\\.1:[0-9]+$"))'
has "Keycloak's heap is set as a share of its memory limit" \
    '.services.keycloak.environment.JAVA_OPTS_KC_HEAP | test("MaxRAMPercentage")'
has "Keycloak mounts the realm and no test users" \
    '[.services.keycloak.volumes[].source] | length == 1 and (.[0] | endswith("realm-dentasoft.json"))'
has "Redis has a password" '.services.redis.environment.DENTASOFT_REDIS_PASSWORD | length > 0'
has "the proxy, the frontend and the backend are read-only and have no capabilities" \
    '[.services.proxy, .services.frontend, .services.app] | all(.read_only == true and .cap_drop == ["ALL"])'
# The limits clamd is started with at the top of this test.
has "clamd's temporary space and memory limit are the ones it is tested with" \
    '(.services.clamav.tmpfs | index("/tmp:size=512m")) != null and (.services.clamav.deploy.resources.limits.memory | tonumber) == 2147483648'
grep -q -x 'MaxThreads 4' "$WORK/infra/staging/clamav/clamd.conf" || fail "clamd.conf does not run four scans at once"
pass "clamd runs four scans at once, as it is tested with"
# desplegar.sh looks for the signatures in this volume, by its name.
has "the signatures volume is the one desplegar.sh checks" '.volumes["clamav-data"].name == "dentasoft-staging_clamav-data"'
# The limits the proxy is started with at the top of this test.
has "the proxy cannot gain privileges, and its memory limit is the one it is tested with" \
    '.services.proxy.security_opt == ["no-new-privileges:true"] and (.services.proxy.deploy.resources.limits.memory | tonumber) == 67108864'

step "desplegar.sh --dry-run"
# Another port than the default for Keycloak's console: a developer's machine may have a local stack on that one.
echo "STAGING_KEYCLOAK_ADMIN_PORT=18180" >>"$ENV_FILE"
OBJECTS_BEFORE=$(environment_objects)
desplegar --dry-run
expect_ok "a correct setup passes the prechecks"
expect_output "it reports no problem" "Dry run: 0 problem(s)"
expect_output "it says nothing was started" "Nothing was started or changed"
expect_output "it says a real run downloads the antivirus signatures first" "a real run downloads them first"
expect_output "it describes the start of the environment" "It would pull the images"
no_secret_in_output "the output shows no secret"
desplegar --dry-run --firmas-antivirus
expect_ok "a dry run of the signatures alone passes"
expect_output "it describes the download of the signatures alone" "would download the antivirus signatures"
# The full dry run above says this, and the one of the signatures alone must not.
[[ "$OUTPUT" != *"It would pull the images"* ]] ||
    fail "a dry run of the signatures alone describes the start of the environment"
pass "it does not describe the start of the environment"
no_secret_in_output "its output shows no secret either"
[[ "$(environment_objects)" == "$OBJECTS_BEFORE" ]] || fail "--dry-run created a container, a network or a volume"
pass "--dry-run created no container, network or volume"

step "desplegar.sh --firmas-antivirus downloads them and ends on its own"
# A real run, from a terminal as the administrator runs it, but of a copy of the script with a project of its own and
# a time limit of 3 minutes: it never touches the signatures of the environment. freshclam's configuration comes from
# a volume, since the daemon cannot see the files of this container: mounted on /etc/clamav, it starts with what the
# image has there (the certificates freshclam checks the signatures with) and takes the environment's freshclam.conf.
SIGNATURES_PROJECT="$RUN_ID-descarga"
docker run --rm -i -v "$RUN_ID-freshclam-conf:/etc/clamav" --entrypoint sh "$(value_of_image CLAMAV_IMAGE)" \
    -c 'cat >/etc/clamav/freshclam.conf' <"$WORK/infra/staging/clamav/freshclam.conf"
cat >"$WORK/infra/compose.prueba-firmas.yml" <<EOF
services:
  freshclam:
    volumes: !override
      - clamav-data:/var/lib/clamav
      - freshclam-conf:/etc/clamav:ro
volumes:
  freshclam-conf:
    external: true
    name: $RUN_ID-freshclam-conf
EOF
COPY="$WORK/infra/staging/desplegar-prueba-firmas.sh"
sed -e "s/^readonly PROJECT=dentasoft-staging$/readonly PROJECT=$SIGNATURES_PROJECT/" \
    -e 's/^readonly SIGNATURES_MINUTES=60$/readonly SIGNATURES_MINUTES=3/' \
    -e 's#-f "\$INFRA/compose.staging.yml")#-f "$INFRA/compose.staging.yml" -f "$INFRA/compose.prueba-firmas.yml")#' \
    "$DESPLEGAR" >"$COPY"
[[ "$(grep -c -e "PROJECT=$SIGNATURES_PROJECT" -e 'SIGNATURES_MINUTES=3$' -e 'compose.prueba-firmas.yml' "$COPY")" -eq 3 ]] ||
    fail "the copy of desplegar.sh for this test did not take its project, time limit and Compose file"
STARTED=$SECONDS
# script gives it a terminal. The outer limit only matters if the script's own limit fails.
run timeout --kill-after 30s 6m script -qec \
    "bash '$COPY' --backend '$PINNED_APP' --frontend '$PINNED_WEB' --firmas-antivirus" /dev/null
OUTPUT=$(printf '%s' "$OUTPUT" | tr -d '\r')
[[ "$CODE" -ne 124 && "$OUTPUT" != *"did not download in"* ]] ||
    fail "the download of the signatures did not end on its own: it waited for its time limit"
expect_ok "it ends on its own after $((SECONDS - STARTED)) s"
expect_output "it checked the three databases in the volume" "the antivirus signatures are downloaded and checked"
expect_output "it started nothing else" "nothing else was started or changed"
docker run --rm --network none --read-only -v "${SIGNATURES_PROJECT}_clamav-data:/firmas:ro" --entrypoint sh \
    "$(value_of_image CLAMAV_IMAGE)" -c \
    'for f in main daily bytecode; do test -s "/firmas/$f.cvd" || test -s "/firmas/$f.cld" || exit 1; done' ||
    fail "the volume does not hold main, daily and bytecode"
pass "the volume holds main, daily and bytecode"
[[ -z "$(docker ps -aq --filter "label=com.docker.compose.project=$SIGNATURES_PROJECT")" ]] ||
    fail "the download left a container behind"
pass "it left no container behind"
remove_signatures_project

step "One deployment at a time"
# The runs below name an image that is not pinned: whatever the lock does, the prechecks stop them, so this test
# can never start the environment.
UNPINNED=registry.dentasoft.test/dentasoft/dentasoft-backend:latest
exec 9>>"$ENV_FILE.lock"
flock --nonblock 9 || fail "the test could not take the lock of the environment"
run bash "$DESPLEGAR" --backend "$UNPINNED" --frontend "$PINNED_WEB"
expect_refused "a real run while another deployment holds the lock" "another deployment of this environment is running"
[[ "$OUTPUT" != *"must be pinned"* ]] || fail "it went on to the prechecks while another deployment held the lock"
pass "it stopped before the prechecks"
run env DENTASOFT_DEPLOY_LOCK_FD=0 bash "$DESPLEGAR" --backend "$UNPINNED" --frontend "$PINNED_WEB"
expect_refused "a descriptor that is not open on the lock file" "another deployment of this environment is running"
desplegar --dry-run
expect_ok "a dry run takes no lock: it still passes while another deployment holds it"
run env DENTASOFT_DEPLOY_LOCK_FD=9 bash "$DESPLEGAR" --backend "$UNPINNED" --frontend "$PINNED_WEB"
expect_refused "launched by the holder of the lock, it goes on to the prechecks" "must be pinned"
expect_output "it says who holds the lock" "launched by the automatic deployment"
exec 9>&-
run bash "$DESPLEGAR" --backend "$UNPINNED" --frontend "$PINNED_WEB"
expect_refused "with the lock free, a real run takes it and goes on to the prechecks" "must be pinned"
[[ "$(environment_objects)" == "$OBJECTS_BEFORE" ]] || fail "a run of the lock test created a container, a network or a volume"
pass "no run created a container, a network or a volume"

step "desplegar.sh reports what is wrong, starting nothing"
run bash "$DESPLEGAR" --dry-run
expect_refused "no images and nothing running to take them from" "no backend image"
run bash "$DESPLEGAR" --backend registry.dentasoft.test/dentasoft/dentasoft-backend:latest --frontend "$PINNED_WEB" --dry-run
expect_refused "the backend image as latest" "must be pinned"
run bash "$DESPLEGAR" --backend "$PINNED_APP" --frontend registry.dentasoft.test/dentasoft/dentasoft-frontend --dry-run
expect_refused "the frontend image without a tag" "must be pinned"
chmod 640 "$ENV_FILE"
desplegar --dry-run
expect_refused "a file other users can read" "not 600"
chmod 600 "$ENV_FILE"
cp -p "$ENV_FILE" "$ENV_FILE.copia"
sed -i 's/^STAGING_BIND_ADDRESS=.*/STAGING_BIND_ADDRESS=10.255.255.254/' "$ENV_FILE"
desplegar --dry-run
expect_refused "an address that is not this machine's" "is not an address of this server"
sed -i 's/^STAGING_BIND_ADDRESS=.*/STAGING_BIND_ADDRESS=0.0.0.0/' "$ENV_FILE"
desplegar --dry-run
expect_refused "every interface for the proxy" "never 0.0.0.0"
cp -p "$ENV_FILE.copia" "$ENV_FILE"
sed -i '/^DENTASOFT_RATE_LIMIT_KEY=/d' "$ENV_FILE"
desplegar --dry-run
expect_refused "a missing variable" "not set in .env.staging: DENTASOFT_RATE_LIMIT_KEY"
cp -p "$ENV_FILE.copia" "$ENV_FILE"
# A malformed key of the encrypted fields would only fail when the application starts.
sed -i 's/^DENTASOFT_CRYPTO_FIELD_KEYS=.*/DENTASOFT_CRYPTO_FIELD_KEYS=1:clave-que-no-se-muestra/' "$ENV_FILE"
desplegar --dry-run
expect_refused "a malformed key of the fields" "DENTASOFT_CRYPTO_FIELD_KEYS is not a list"
[[ "$OUTPUT" != *clave-que-no-se-muestra* ]] || fail "the output shows the malformed key"
pass "the malformed key is not shown"
cp -p "$ENV_FILE.copia" "$ENV_FILE"
sed -i 's/^DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY=.*/DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY=7/' "$ENV_FILE"
desplegar --dry-run
expect_refused "an active version without its key" "DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY is not one of the versions"
cp -p "$ENV_FILE.copia" "$ENV_FILE"
sed -i 's/^DENTASOFT_CRYPTO_BLIND_INDEX_KEY=.*/DENTASOFT_CRYPTO_BLIND_INDEX_KEY=abc/' "$ENV_FILE"
desplegar --dry-run
expect_refused "a malformed key of the blind index" "DENTASOFT_CRYPTO_BLIND_INDEX_KEY is not 64 hexadecimal digits"
cp -p "$ENV_FILE.copia" "$ENV_FILE"
sed -i 's/^DENTASOFT_S3_SSE_KEK=.*/DENTASOFT_S3_SSE_KEK=clave-que-no-se-muestra/' "$ENV_FILE"
desplegar --dry-run
expect_refused "a malformed master key of SeaweedFS" "DENTASOFT_S3_SSE_KEK is not 64 hexadecimal digits"
[[ "$OUTPUT" != *clave-que-no-se-muestra* ]] || fail "the output shows the malformed master key"
pass "the malformed master key is not shown"
cp -p "$ENV_FILE.copia" "$ENV_FILE"
sed -i 's/^DENTASOFT_ERASURE_RECORD_KEY=.*/DENTASOFT_ERASURE_RECORD_KEY=clave-que-no-se-muestra/' "$ENV_FILE"
desplegar --dry-run
expect_refused "a malformed key of the destruction records" "DENTASOFT_ERASURE_RECORD_KEY is not 64 hexadecimal digits"
[[ "$OUTPUT" != *clave-que-no-se-muestra* ]] || fail "the output shows the malformed key of the records"
pass "the malformed key of the records is not shown"
cp -p "$ENV_FILE.copia" "$ENV_FILE"
# Compose quotes the value of a line it cannot read: its message must never reach the output.
REDIS_SECRET=$(value DENTASOFT_REDIS_PASSWORD)
sed -i 's/^DENTASOFT_REDIS_PASSWORD=/DENTASOFT_REDIS_PASSWORD="/' "$ENV_FILE"
desplegar --dry-run
expect_refused "a line of the file Compose cannot read" "does not accept the configuration"
[[ "$OUTPUT" != *"$REDIS_SECRET"* ]] || fail "the output shows the value of the line Compose could not read"
pass "the message of Compose, which quotes that value, is not shown"
cp -p "$ENV_FILE.copia" "$ENV_FILE"
echo "COMPOSE_PROJECT_NAME=otro-proyecto" >>"$ENV_FILE"
desplegar --dry-run
expect_refused "a setting of Compose in the file" "sets a COMPOSE_ variable"
cp -p "$ENV_FILE.copia" "$ENV_FILE"
# A file Git tracks, given by a relative path with a directory: the check must still find it.
cp -p "$ENV_FILE" "$WORK/infra/staging/seguido.env"
git -C "$WORK" add -f infra/staging/seguido.env
run env -C "$WORK" bash "$DESPLEGAR" --backend "$PINNED_APP" --frontend "$PINNED_WEB" \
    --fichero-env infra/staging/seguido.env --dry-run
expect_refused "a file Git tracks, given by a relative path" "is tracked by Git"
git -C "$WORK" rm -q --cached infra/staging/seguido.env
rm -f "$WORK/infra/staging/seguido.env"
# No service of the environment has a profile (checked above), so COMPOSE_PROFILES could add none: it must only not
# stop the deployment.
run env COMPOSE_PROJECT_NAME=otro-proyecto COMPOSE_PROFILES=antivirus \
    bash "$DESPLEGAR" --backend "$PINNED_APP" --frontend "$PINNED_WEB" --dry-run
expect_ok "settings of Compose left in the shell do not stop it"
expect_output "the project is still the environment's" "project $PROJECT:"
sed -i 's/^STAGING_KEYCLOAK_ADMIN_PORT=.*/STAGING_KEYCLOAK_ADMIN_PORT=9000/' "$ENV_FILE"
desplegar --dry-run
expect_refused "port 9000 for Keycloak's console" "cannot be 9000"
mv -f "$ENV_FILE.copia" "$ENV_FILE"

docker network create --subnet 172.31.250.0/24 "$RUN_ID-red" >/dev/null
desplegar --dry-run
expect_refused "the proxy's subnet used by another network" "already uses 172.31.250.0/24"
docker network rm "$RUN_ID-red" >/dev/null

step "A container of another project holds port 443"
HOLDER="$RUN_ID-ocupa-443"
CADDY=$(sed -n 's/^CADDY_IMAGE=//p' "$WORK/infra/staging/imagenes.env")
if docker run -d --name "$HOLDER" -p 443:80 "$CADDY" >/dev/null 2>&1; then
    desplegar --dry-run
    expect_refused "port 443 held by another container" "port 443 is held by the container '$HOLDER'"
    expect_output "it tells the administrator how to stop it" "docker stop $HOLDER"
    [[ "$(docker inspect --format '{{.State.Running}}' "$HOLDER")" == true ]] ||
        fail "desplegar.sh stopped a container that is not part of the environment"
    pass "the container is still running: the script never stops it"
    docker rm -f "$HOLDER" >/dev/null
elif [[ -n "${CI:-}" ]]; then
    fail "could not start a container on port 443 to test with"
else
    docker rm -f "$HOLDER" >/dev/null 2>&1 || true
    skip "port 443 of this machine is not free, so a container cannot hold it for the test (the CI runs it)"
fi
[[ "$(environment_objects)" == "$OBJECTS_BEFORE" ]] || fail "a refused run created a container, a network or a volume"
pass "no run created a container, a network or a volume of the environment"

printf '\n%d checks passed, %d skipped.\n' "$PASSED" "$SKIPPED"
