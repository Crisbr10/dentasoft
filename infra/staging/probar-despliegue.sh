#!/usr/bin/env bash
# shellcheck disable=SC2016  # the jq filters and the simulated commands below are literal text
#
# Tests despliegue-automatico.sh (M03-T04, ADR 0023) in a disposable Ubuntu 24.04 container, through its command
# line. Nothing real is deployed and nothing outside the container is touched:
#   - "GitHub" is a Git repository in the container (the origin of the clone) and a simulated curl that answers the
#     two requests the script makes (the checks of a commit and the attestations of a digest);
#   - "the registry" and "cosign" are a simulated docker: `pull` knows which images exist and their digests, and
#     `run` accepts an attestation only when the digest, the identity, the issuer and the commit it is asked to
#     verify are the ones the attestation holds, and only with the pinned cosign image;
#   - desplegar.sh is a stub in that repository: it records how it was called and fails when the test says so.
# The real cosign was checked by hand against a real attestation (see the ADR); this test checks what the script
# asks it and what it does with the answer.
#
# It checks that the script:
#   - asks nothing when main has not moved, and deploys the last commit of main whose ci-ok is green, with both
#     images pinned by the digest it verified;
#   - deploys nothing while ci-ok is running, failed, comes from another app, or the API does not answer;
#   - deploys nothing when an image is missing, has no attestation, or its attestation names another commit,
#     another workflow or ref, another issuer or another digest;
#   - refuses a clone with local changes, a clone that is not exactly at the verified commit, and a main that does
#     not descend from what is deployed;
#   - leaves everything as it was when the prechecks fail, goes back to the previous version when the start fails,
#     never retries that commit, and pauses itself when it cannot go back;
#   - never runs twice at once, and hands its lock to desplegar.sh;
#   - leaves the files it checks out readable by the containers that mount them, whatever umask it starts with;
#   - pauses, resumes, reports its state, records every deployment without secrets and rotates that record.
#
# It needs Docker and Internet access (apt).
#
# Usage, from the repository root:
#   bash infra/staging/probar-despliegue.sh
set -euo pipefail
# Git Bash on Windows would turn the container paths of docker commands into Windows paths.
export MSYS_NO_PATHCONV=1

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
readonly IMAGE=dentasoft-despliegue-prueba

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
    [[ "$CODE" -ne 0 ]] || fail "$1: the script ended with status 0"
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

# ---------------------------------------------------------------------------------------------------------------
# Outside: builds the test image and runs this same script inside it.
# ---------------------------------------------------------------------------------------------------------------
if [[ "${1:-}" != --dentro && "${1:-}" != --dentro-root ]]; then
    # A Windows path for Docker Desktop when the test runs from Git Bash.
    REPO=$(cd "$HERE/../.." && { pwd -W 2>/dev/null || pwd; })
    step "Test image"
    # Ubuntu 24.04 as on the server (GNU tools, flock from util-linux), by tag: the image is only used by this test.
    docker build -q -t "$IMAGE" - >/dev/null <<'EOF'
FROM ubuntu:24.04
RUN apt-get update \
    && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends git jq ca-certificates \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --create-home --shell /bin/bash operador
EOF
    pass "image built"
    docker run --rm --user root -v "$REPO:/src:ro" "$IMAGE" bash /src/infra/staging/probar-despliegue.sh --dentro-root
    docker run --rm --user operador -v "$REPO:/src:ro" "$IMAGE" bash /src/infra/staging/probar-despliegue.sh --dentro
    exit 0
fi

# ---------------------------------------------------------------------------------------------------------------
# Inside the container.
# ---------------------------------------------------------------------------------------------------------------
readonly REPOSITORY=ejemplo/dentasoft
readonly IDENTITY=https://github.com/ejemplo/dentasoft/.github/workflows/ci.yml@refs/heads/main
readonly ISSUER=https://token.actions.githubusercontent.com
readonly COSIGN=registry.dentasoft.test/cosign:v0.0.0@sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
# A value for the secrets file of the test, made up on every run: nothing that looks like a secret is in Git.
SECRET=$(head -c 12 /dev/urandom | od -An -tx1 | tr -d ' \n')
readonly SECRET
BASE=""
FAKE=""
ORIGIN=""
CLONE=""
STATE=""
C0=""

if [[ "$1" == --dentro-root ]]; then
    step "Root"
    BASE=$(mktemp -d)
    mkdir -p "$BASE/repo/infra/staging" "$BASE/estado"
    cp /src/infra/staging/despliegue-automatico.sh "$BASE/repo/infra/staging/"
    run env DENTASOFT_DEPLOY_REPOSITORY=$REPOSITORY DENTASOFT_DEPLOY_STATE="$BASE/estado" \
        bash "$BASE/repo/infra/staging/despliegue-automatico.sh" comprobar
    expect_refused "root" "never as root"
    exit 0
fi

git_origin() { git -C "$ORIGIN" -c user.name=prueba -c user.email=prueba@dentasoft.test "$@"; }

# setup: a new world. The origin has one commit, C0, which is deployed: the clone is there and its images run.
setup() {
    BASE=$(mktemp -d)
    FAKE=$BASE/fake
    ORIGIN=$BASE/origen
    CLONE=$BASE/repo
    STATE=$BASE/estado
    mkdir -p "$FAKE/bin" "$FAKE/checks" "$FAKE/attestations" "$FAKE/registry" "$STATE" "$ORIGIN/infra/staging"
    : >"$FAKE/curl.calls"
    : >"$FAKE/docker.calls"
    : >"$FAKE/desplegar.calls"
    : >"$FAKE/fail-dry-run"
    : >"$FAKE/fail-start"
    printf '%s\n' "$COSIGN" >"$FAKE/cosign-image"

    cat >"$FAKE/bin/curl" <<'EOF'
#!/usr/bin/env bash
# Simulated curl: the GitHub API of the test. It answers only for the repository of the test.
set -euo pipefail
out=""
url=""
while [[ $# -gt 0 ]]; do
    case $1 in
        --output)
            out=$2
            shift 2
            ;;
        --write-out | --header | --max-time | --retry)
            shift 2
            ;;
        --*) shift ;;
        *)
            url=$1
            shift
            ;;
    esac
done
echo "$url" >>"$FAKE/curl.calls"
[[ ! -e "$FAKE/api-down" ]] || exit 7
# A failure of the attestations API that says something, in several lines, as a tool may.
if [[ -s "$FAKE/attestations-error" && "$url" == */attestations/* ]]; then
    cat "$FAKE/attestations-error" >&2
    exit 7
fi
path=${url#https://api.github.com/repos/ejemplo/dentasoft/}
if [[ "$path" == "$url" ]]; then
    printf 000
    exit 6
fi
case $path in
    commits/*/check-runs\?check_name=ci-ok*)
        commit=${path#commits/}
        commit=${commit%%/*}
        if [[ -f "$FAKE/checks/$commit.json" ]]; then
            cp "$FAKE/checks/$commit.json" "$out"
        else
            echo '{"total_count":0,"check_runs":[]}' >"$out"
        fi
        printf 200
        ;;
    attestations/sha256:*)
        digest=${path#attestations/sha256:}
        digest=${digest%%\?*}
        if [[ -f "$FAKE/attestations/$digest.json" ]]; then
            cp "$FAKE/attestations/$digest.json" "$out"
            printf 200
        else
            echo '{"message":"Not Found"}' >"$out"
            printf 404
        fi
        ;;
    *) printf 404 ;;
esac
EOF

    cat >"$FAKE/bin/docker" <<'EOF'
#!/usr/bin/env bash
# Simulated docker: the registry (pull), the running environment (ps) and cosign (run).
set -euo pipefail
printf '%s\n' "$*" >>"$FAKE/docker.calls"
case $1 in
    pull)
        ref=${*: -1}
        name=${ref%:*}
        tag=${ref##*:}
        file="$FAKE/registry/${name##*/}/$tag"
        if [[ ! -f "$file" ]]; then
            echo "Error response from daemon: manifest unknown" >&2
            exit 1
        fi
        echo "$tag: Pulling from ${name#*/}"
        echo "Digest: $(cat "$file")"
        echo "Status: Image is up to date for $ref"
        echo "$ref"
        ;;
    ps)
        # The container of a service is named after it, and exists while the service has an image.
        service=$(printf '%s\n' "$@" | sed -n 's/^label=com\.docker\.compose\.service=//p')
        [[ ! -s "$FAKE/running.$service" ]] || echo "$service"
        ;;
    inspect)
        # inspect --format <template> <container>: the image it was created from, or the local image it runs.
        case $3 in
            '{{.Config.Image}}') cat "$FAKE/running.$4" ;;
            '{{.Image}}') echo "image-of-$4" ;;
            *) exit 64 ;;
        esac
        ;;
    image)
        # image inspect --format <template> <image>: the digests the registry gave to the local image.
        cat "$FAKE/repodigests.${5#image-of-}" 2>/dev/null || true
        ;;
    run)
        bundle=""
        image=""
        previous=""
        declare -A flag=()
        shift
        while [[ $# -gt 0 ]]; do
            case $1 in
                -v)
                    bundle=${2%%:*}
                    shift 2
                    ;;
                verify-blob-attestation)
                    image=$previous
                    shift
                    while [[ $# -gt 0 ]]; do
                        flag[$1]=${2:-}
                        shift 2 || shift
                    done
                    ;;
                *)
                    previous=$1
                    shift
                    ;;
            esac
        done
        # Only the pinned image is cosign.
        [[ "$image" == "$(cat "$FAKE/cosign-image")" ]] || exit 125
        [[ "${flag[--bundle]}" == /bundle.json && "${flag[--digestAlg]}" == sha256 ]] || exit 2
        if jq -e --arg digest "${flag[--digest]}" --arg identity "${flag[--certificate-identity]}" \
            --arg issuer "${flag[--certificate-oidc-issuer]}" \
            --arg commit "${flag[--certificate-github-workflow-sha]}" --arg type "${flag[--type]}" '
                .fake.digest == $digest and .fake.identity == $identity and .fake.issuer == $issuer
                and .fake.commit == $commit and $type == "slsaprovenance1"' "$bundle" >/dev/null; then
            echo "Verified OK" >&2
        else
            echo "Error: no matching CertificateIdentity or digest (simulated)" >&2
            exit 1
        fi
        ;;
    *) exit 64 ;;
esac
EOF
    chmod +x "$FAKE/bin/curl" "$FAKE/bin/docker"

    git init -q -b main "$ORIGIN"
    cp /src/infra/staging/despliegue-automatico.sh "$ORIGIN/infra/staging/"
    printf 'COSIGN_IMAGE=%s\n' "$COSIGN" >"$ORIGIN/infra/staging/imagenes.env"
    printf '.env.*\n' >"$ORIGIN/.gitignore"
    cat >"$ORIGIN/infra/staging/desplegar.sh" <<'EOF'
#!/usr/bin/env bash
# Stub of desplegar.sh: records the commit it runs from, the lock it was handed and its arguments.
set -euo pipefail
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
backend=""
frontend=""
dry_run=0
arguments=$*
while [[ $# -gt 0 ]]; do
    case $1 in
        --backend)
            backend=$2
            shift 2
            ;;
        --frontend)
            frontend=$2
            shift 2
            ;;
        --dry-run)
            dry_run=1
            shift
            ;;
        *) shift ;;
    esac
done
lock=$(readlink "/proc/$$/fd/${DENTASOFT_DEPLOY_LOCK_FD:-none}" 2>/dev/null || echo none)
echo "head=$(git -C "$here" rev-parse HEAD) lock=$lock args=$arguments" >>"$FAKE/desplegar.calls"
echo "desplegar.sh (stub) $arguments"
if [[ "$dry_run" -eq 1 ]]; then
    ! grep -q -x -F -e "$backend" "$FAKE/fail-dry-run" || exit 1
    exit 0
fi
# A start that fails leaves the new images running, as the real one may.
printf '%s\n' "$backend" >"$FAKE/running.app"
printf '%s\n' "$frontend" >"$FAKE/running.frontend"
# A person pauses the automatic deployment while it starts.
[[ ! -s "$FAKE/pause-during-start" ]] || echo "paused by a person" >"$(cat "$FAKE/pause-during-start")"
! grep -q -x -F -e "$backend" "$FAKE/fail-start" || exit 1
EOF
    git_origin add -A
    git_origin commit -q -m "C0"
    C0=$(git_origin rev-parse HEAD)

    git clone -q "$ORIGIN" "$CLONE"
    git -C "$CLONE" switch -q --detach "$C0"
    printf 'POSTGRES_PASSWORD=%s\n' "$SECRET" >"$CLONE/infra/.env.staging"
    chmod 600 "$CLONE/infra/.env.staging"
    printf 'COMMIT=%s\nFECHA=2026-01-01T00:00:00Z\n' "$C0" >"$STATE/desplegado"
    printf 'ghcr.io/ejemplo/dentasoft-backend:%s\n' "$C0" >"$FAKE/running.app"
    printf 'ghcr.io/ejemplo/dentasoft-frontend:%s\n' "$C0" >"$FAKE/running.frontend"
    # The environment was started by hand, from tags: only the local images know their digests.
    printf 'ghcr.io/ejemplo/otra-imagen@%s\nghcr.io/ejemplo/dentasoft-backend@%s\n' \
        "$(digest_of "otra-$C0")" "$(digest_of "backend-$C0")" >"$FAKE/repodigests.app"
    printf 'ghcr.io/ejemplo/dentasoft-frontend@%s\n' "$(digest_of "frontend-$C0")" >"$FAKE/repodigests.frontend"
}

# new_commit <label>: adds a commit to main of the origin and prints its hash.
new_commit() {
    echo "$1" >"$ORIGIN/cambio.txt"
    git_origin add -A
    git_origin commit -q -m "$1"
    git_origin rev-parse HEAD
}
# ci <commit> <status> <conclusion> [app]: the ci-ok check run of the commit.
ci() {
    jq -n --arg status "$2" --arg conclusion "$3" --arg app "${4:-github-actions}" '
        {total_count: 1, check_runs: [{name: "ci-ok", status: $status, app: {slug: $app},
            conclusion: (if $conclusion == "" then null else $conclusion end)}]}' >"$FAKE/checks/$1.json"
}
digest_of() { printf 'sha256:%s' "$(printf '%s' "$1" | sha256sum | cut -d ' ' -f 1)"; }
# publish <backend|frontend> <commit>: the image exists in the registry.
publish() {
    mkdir -p "$FAKE/registry/dentasoft-$1"
    digest_of "$1-$2" >"$FAKE/registry/dentasoft-$1/$2"
}
# attest <backend|frontend> <commit> [identity] [issuer] [attested commit] [attested digest]
attest() {
    local digest
    digest=$(digest_of "$1-$2")
    jq -n --arg digest "${6:-${digest#sha256:}}" --arg identity "${3:-$IDENTITY}" --arg issuer "${4:-$ISSUER}" \
        --arg commit "${5:-$2}" '
        {attestations: [{bundle: {fake: {digest: $digest, identity: $identity, issuer: $issuer, commit: $commit}}}]}' \
        >"$FAKE/attestations/${digest#sha256:}.json"
}
# green <commit>: ci-ok passed and both images are published and attested by the workflow, on main, at the commit.
green() {
    ci "$1" completed success
    publish backend "$1"
    attest backend "$1"
    publish frontend "$1"
    attest frontend "$1"
}
image_ref() { printf 'ghcr.io/ejemplo/dentasoft-%s:%s@%s' "$1" "$2" "$(digest_of "$1-$2")"; }
poll() {
    run env PATH="$FAKE/bin:$PATH" FAKE="$FAKE" DENTASOFT_DEPLOY_REPOSITORY=$REPOSITORY \
        DENTASOFT_DEPLOY_STATE="$STATE" "${EXTRA_ENV[@]}" bash "$CLONE/infra/staging/despliegue-automatico.sh" "$@"
}
EXTRA_ENV=(LC_ALL=C)
deployed() { sed -n 's/^COMMIT=//p' "$STATE/desplegado"; }
clone_head() { git -C "$CLONE" rev-parse HEAD; }
calls() { wc -l <"$FAKE/$1.calls" | tr -d ' '; }
forget_calls() {
    : >"$FAKE/curl.calls"
    : >"$FAKE/docker.calls"
    : >"$FAKE/desplegar.calls"
}
# untouched <what>: nothing was deployed and the clone and the state are where setup left them.
untouched() {
    [[ "$(calls desplegar)" -eq 0 ]] || fail "$1: desplegar.sh was run"
    [[ "$(clone_head)" == "$C0" ]] || fail "$1: the clone moved to $(clone_head)"
    [[ "$(deployed)" == "$C0" ]] || fail "$1: the deployed commit changed"
    pass "$1: desplegar.sh was not run, and the clone and the deployed commit did not change"
}

step "Configuration"
setup
run env PATH="$FAKE/bin:$PATH" FAKE="$FAKE" DENTASOFT_DEPLOY_STATE="$STATE" \
    bash "$CLONE/infra/staging/despliegue-automatico.sh" comprobar
expect_refused "no repository" "DENTASOFT_DEPLOY_REPOSITORY"
run env PATH="$FAKE/bin:$PATH" FAKE="$FAKE" DENTASOFT_DEPLOY_STATE="$STATE" \
    DENTASOFT_DEPLOY_REPOSITORY='ejemplo/dentasoft/../otro' bash "$CLONE/infra/staging/despliegue-automatico.sh" comprobar
expect_refused "a repository that is not <owner>/<repository>" "DENTASOFT_DEPLOY_REPOSITORY"
run env PATH="$FAKE/bin:$PATH" FAKE="$FAKE" DENTASOFT_DEPLOY_REPOSITORY=$REPOSITORY \
    DENTASOFT_DEPLOY_STATE="$BASE/no-existe" bash "$CLONE/infra/staging/despliegue-automatico.sh" comprobar
expect_refused "a state directory that does not exist" "DENTASOFT_DEPLOY_STATE"
poll desconocido
expect_refused "an unknown command" "Usage"
rm "$STATE/desplegado"
poll comprobar
expect_refused "no deployed commit in the state" "desplegado"
sed -i 's/^COSIGN_IMAGE=.*/COSIGN_IMAGE=registry.dentasoft.test\/cosign:latest/' "$CLONE/infra/staging/imagenes.env"
git -C "$CLONE" -c user.name=prueba -c user.email=prueba@dentasoft.test commit -q -a -m "cosign sin fijar"
printf 'COMMIT=%s\n' "$(clone_head)" >"$STATE/desplegado"
poll comprobar
expect_refused "a cosign image that is not pinned by digest" "COSIGN_IMAGE"

step "Main has not moved"
setup
poll comprobar
expect_ok "nothing to do"
expect_output "it says so" "Up to date"
same "the API was not asked" "$(calls curl)" 0
untouched "up to date"

step "A new commit with ci-ok green and both images attested"
setup
C1=$(new_commit "C1")
green "$C1"
poll comprobar
expect_ok "deployed"
same "desplegar.sh ran the prechecks and then the start" "$(calls desplegar)" 2
same "the prechecks ran from the verified commit, with both images pinned by digest" \
    "$(sed -n 1p "$FAKE/desplegar.calls")" \
    "head=$C1 lock=$CLONE/infra/.env.staging.lock args=--backend $(image_ref backend "$C1") --frontend $(image_ref frontend "$C1") --dry-run"
same "the start ran the same way, holding the lock of the environment" \
    "$(sed -n 2p "$FAKE/desplegar.calls")" \
    "head=$C1 lock=$CLONE/infra/.env.staging.lock args=--backend $(image_ref backend "$C1") --frontend $(image_ref frontend "$C1")"
same "the clone is at the deployed commit" "$(clone_head)" "$C1"
same "the state names the deployed commit" "$(deployed)" "$C1"
same "the state names the backend image" "$(sed -n 's/^BACKEND=//p' "$STATE/desplegado")" "$(image_ref backend "$C1")"
same "the state names the frontend image" "$(sed -n 's/^FRONTEND=//p' "$STATE/desplegado")" "$(image_ref frontend "$C1")"
grep -q -E "^[0-9T:Z-]+ commit=$C1 resultado=ok " "$STATE/despliegues.log" || fail "the record has no line for the deployment"
pass "the record has one line with the date, the commit and the result"
grep -q -F -e "check-runs?check_name=ci-ok" "$FAKE/curl.calls" || fail "the ci-ok check of the commit was not asked for"
pass "it asked the API for the ci-ok check of the commit"
COSIGN_CALL=$(grep -F -e verify-blob-attestation "$FAKE/docker.calls" | head -n 1)
for expected in "$COSIGN verify-blob-attestation" "--certificate-identity $IDENTITY" "--certificate-oidc-issuer $ISSUER" \
    "--certificate-github-workflow-sha $C1" "--type slsaprovenance1" \
    "--digest $(digest_of "backend-$C1" | cut -d : -f 2)"; do
    [[ "$COSIGN_CALL" == *"$expected"* ]] || fail "cosign was not asked for: $expected"
done
pass "cosign (the pinned image) was asked for the exact identity, the issuer, the commit and the digest"
[[ "$COSIGN_CALL" != *regexp* ]] || fail "cosign was given a regular expression"
pass "no regular expression was given to cosign"
[[ "$OUTPUT" != *"$SECRET"* ]] || fail "a secret was shown"
! grep -q -F -e "$SECRET" "$STATE/despliegues.log" || fail "a secret was recorded"
pass "neither the output nor the record contains a value of the secrets file"
forget_calls
poll comprobar
expect_ok "a second run"
same "it deploys nothing again" "$(calls desplegar)" 0

step "The files of the clone stay readable by the containers that mount them"
setup
C1=$(new_commit "C1")
green "$C1"
# The service runs with a restrictive umask. Compose mounts files of the clone into containers that run as other
# users: what the deployment checks out must stay readable by them.
umask 077
poll comprobar
umask 022
expect_ok "deployed under a restrictive umask"
same "a file the deployment checked out is readable by everyone" "$(stat -c %a "$CLONE/cambio.txt")" 644
same "the secrets file keeps its mode" "$(stat -c %a "$CLONE/infra/.env.staging")" 600

step "ci-ok is not green"
setup
C1=$(new_commit "C1")
green "$C1"
ci "$C1" in_progress ""
poll comprobar
expect_ok "ci-ok still running"
expect_output "it waits" "Nothing to deploy"
untouched "ci-ok running"
ci "$C1" completed failure
poll comprobar
expect_ok "ci-ok failed"
untouched "ci-ok failed"
ci "$C1" completed success otra-app
poll comprobar
expect_ok "a check named ci-ok created by another app"
untouched "ci-ok of another app"
rm "$FAKE/checks/$C1.json"
poll comprobar
expect_ok "no check yet"
untouched "no check"

step "The last green commit, not just the last commit"
setup
C1=$(new_commit "C1")
green "$C1"
C2=$(new_commit "C2")
green "$C2"
ci "$C2" completed failure
poll comprobar
expect_ok "the newest commit failed its CI and the one before passed"
same "the one before is deployed" "$(deployed)" "$C1"
same "the clone is there" "$(clone_head)" "$C1"

step "The API does not answer"
setup
C1=$(new_commit "C1")
green "$C1"
touch "$FAKE/api-down"
poll comprobar
expect_refused "the API is down" "GitHub API"
untouched "API down"

step "Images and attestations"
setup
C1=$(new_commit "C1")
green "$C1"
rm "$FAKE/registry/dentasoft-frontend/$C1"
poll comprobar
expect_refused "the frontend image is not in the registry" "frontend image"
untouched "image missing"
green "$C1"
rm "$FAKE/attestations/$(digest_of "frontend-$C1" | cut -d : -f 2).json"
poll comprobar
expect_refused "the frontend image has no attestation" "no attestation"
untouched "no attestation"
green "$C1"
attest backend "$C1" "$IDENTITY" "$ISSUER" "$C0"
poll comprobar
expect_refused "an attestation of another commit" "backend image"
untouched "attestation of another commit"
green "$C1"
attest backend "$C1" "https://github.com/ejemplo/dentasoft/.github/workflows/ci.yml@refs/pull/7/merge"
poll comprobar
expect_refused "an attestation signed from a pull request" "backend image"
untouched "attestation from another ref"
green "$C1"
attest backend "$C1" "https://github.com/ejemplo/dentasoft/.github/workflows/otro.yml@refs/heads/main"
poll comprobar
expect_refused "an attestation signed by another workflow" "backend image"
untouched "attestation of another workflow"
green "$C1"
attest backend "$C1" "https://github.com/otro/dentasoft/.github/workflows/ci.yml@refs/heads/main"
poll comprobar
expect_refused "an attestation signed by another repository" "backend image"
untouched "attestation of another repository"
green "$C1"
attest frontend "$C1" "$IDENTITY" "https://accounts.dentasoft.test"
poll comprobar
expect_refused "an attestation from another issuer" "frontend image"
untouched "attestation from another issuer"
green "$C1"
attest frontend "$C1" "$IDENTITY" "$ISSUER" "$C1" "$(digest_of otra-imagen | cut -d : -f 2)"
poll comprobar
expect_refused "an attestation of another digest" "frontend image"
untouched "attestation of another digest"
grep -q -E " commit=$C1 resultado=rechazado " "$STATE/despliegues.log" || fail "the refusal is not in the record"
pass "the refusal is in the record"
BEFORE=$(wc -l <"$STATE/despliegues.log")
poll comprobar
same "the same refusal is recorded once, not on every run" "$(wc -l <"$STATE/despliegues.log")" "$BEFORE"
green "$C1"
poll comprobar
expect_ok "with correct attestations again"
same "it is deployed" "$(deployed)" "$C1"

step "The clone"
setup
C1=$(new_commit "C1")
green "$C1"
echo "cambio local" >>"$CLONE/infra/staging/desplegar.sh"
poll comprobar
expect_refused "a tracked file changed in the clone" "local changes"
[[ "$(calls desplegar)" -eq 0 && "$(deployed)" == "$C0" ]] || fail "it deployed from a clone with local changes"
pass "nothing was deployed"
git -C "$CLONE" checkout -q -- infra/staging/desplegar.sh
echo "fichero nuevo" >"$CLONE/sin-seguimiento.txt"
poll comprobar
expect_refused "an untracked file in the clone" "local changes"
[[ "$(calls desplegar)" -eq 0 && "$(deployed)" == "$C0" ]] || fail "it deployed from a clone with an untracked file"
pass "nothing was deployed"
rm "$CLONE/sin-seguimiento.txt"
# Something moves the clone between the verification and the first command run from it.
cat >"$CLONE/.git/hooks/post-checkout" <<EOF
#!/usr/bin/env bash
[[ "\$2" != "$C1" ]] || git update-ref --no-deref HEAD "$C0"
EOF
chmod +x "$CLONE/.git/hooks/post-checkout"
poll comprobar
expect_refused "the clone is not at the verified commit" "not exactly at the verified commit"
same "nothing of the repository was run" "$(calls desplegar)" 0
same "the deployed commit did not change" "$(deployed)" "$C0"
rm "$CLONE/.git/hooks/post-checkout"

step "Main does not descend from what is deployed"
setup
git_origin checkout -q --orphan otra
git_origin commit -q -m "otra historia"
git_origin branch -q -M main
OTHER=$(git_origin rev-parse HEAD)
green "$OTHER"
poll comprobar
expect_refused "main was rewritten" "does not descend"
untouched "main rewritten"

step "The prechecks of desplegar.sh fail"
setup
C1=$(new_commit "C1")
green "$C1"
image_ref backend "$C1" >"$FAKE/fail-dry-run"
printf '\n' >>"$FAKE/fail-dry-run"
poll comprobar
expect_refused "the prechecks fail" "prechecks"
same "only the prechecks ran: nothing was started" "$(calls desplegar)" 1
same "the clone is back at the previous commit" "$(clone_head)" "$C0"
same "the deployed commit did not change" "$(deployed)" "$C0"
grep -q -E " commit=$C1 resultado=fallo " "$STATE/despliegues.log" || fail "the failure is not in the record"
pass "the failure is in the record"
forget_calls
: >"$FAKE/fail-dry-run"
poll comprobar
expect_ok "the next run"
same "the commit that failed is not tried again" "$(calls desplegar)" 0
poll estado
expect_output "estado names the commit that failed" "$C1"

step "The start fails"
setup
C1=$(new_commit "C1")
green "$C1"
image_ref backend "$C1" >"$FAKE/fail-start"
printf '\n' >>"$FAKE/fail-start"
poll comprobar
expect_refused "the start fails" "previous version"
same "prechecks, start, and the previous version again" "$(calls desplegar)" 3
# The environment ran images started by hand from a tag: going back pins them to the digest of the local image
# that ran, so the registry is never asked again what the tag is now.
same "the previous version was started from the previous commit, with the images that ran before, by digest" \
    "$(sed -n 3p "$FAKE/desplegar.calls")" \
    "head=$C0 lock=$CLONE/infra/.env.staging.lock args=--backend $(image_ref backend "$C0") --frontend $(image_ref frontend "$C0")"
same "the clone is back at the previous commit" "$(clone_head)" "$C0"
same "the deployed commit did not change" "$(deployed)" "$C0"
grep -q -E " commit=$C1 resultado=fallo " "$STATE/despliegues.log" || fail "the failure is not in the record"
grep -q -E " commit=$C0 resultado=restaurado " "$STATE/despliegues.log" || fail "the restoration is not in the record"
pass "the record has the failure and the restoration"
[[ ! -e "$STATE/PAUSADO" ]] || fail "it paused itself although the previous version started"
pass "it is not paused"
forget_calls
poll comprobar
expect_ok "the next run"
same "the commit that failed is not tried again" "$(calls desplegar)" 0
C2=$(new_commit "C2")
green "$C2"
poll comprobar
expect_ok "a newer commit"
same "the newer commit is deployed" "$(deployed)" "$C2"
[[ ! -e "$STATE/fallido" ]] || fail "the failed commit is still marked after a later deployment"
pass "the mark of the failed commit is gone"

step "The start fails and the previous version does not start either"
setup
C1=$(new_commit "C1")
green "$C1"
{
    image_ref backend "$C1"
    printf '\n'
    image_ref backend "$C0"
    printf '\n'
} >"$FAKE/fail-start"
poll comprobar
expect_refused "nothing starts" "paused"
[[ -s "$STATE/PAUSADO" ]] || fail "it did not pause itself"
pass "it paused itself, with the reason"
grep -q -E " resultado=pausado " "$STATE/despliegues.log" || fail "the pause is not in the record"
pass "the pause is in the record"
forget_calls
: >"$FAKE/fail-start"
poll comprobar
expect_ok "the next run, paused"
expect_output "it says it is paused" "Paused"
same "it asks nothing" "$(calls curl)" 0
same "it deploys nothing" "$(calls desplegar)" 0

step "Going back uses the verified digests, and nothing that is not pinned"
setup
C1=$(new_commit "C1")
green "$C1"
poll comprobar
expect_ok "a first deployment"
C2=$(new_commit "C2")
green "$C2"
image_ref backend "$C2" >"$FAKE/fail-start"
printf '\n' >>"$FAKE/fail-start"
forget_calls
poll comprobar
expect_refused "the start of the next commit fails" "previous version"
same "it goes back to the images it verified and deployed, by their digests" \
    "$(sed -n 3p "$FAKE/desplegar.calls")" \
    "head=$C1 lock=$CLONE/infra/.env.staging.lock args=--backend $(image_ref backend "$C1") --frontend $(image_ref frontend "$C1")"
setup
C1=$(new_commit "C1")
green "$C1"
# The local image of the backend that runs has no digest of its repository: nothing says what the registry gave.
printf 'ghcr.io/ejemplo/otra-imagen@%s\n' "$(digest_of "otra-$C0")" >"$FAKE/repodigests.app"
image_ref backend "$C1" >"$FAKE/fail-start"
printf '\n' >>"$FAKE/fail-start"
poll comprobar
expect_refused "the start fails and the previous backend cannot be pinned" "pinned by its digest"
same "prechecks and start, and nothing is started from a tag" "$(calls desplegar)" 2
[[ -s "$STATE/PAUSADO" ]] || fail "it did not pause itself"
pass "it paused itself"

step "A pause made while it deploys does not cancel going back"
setup
C1=$(new_commit "C1")
green "$C1"
image_ref backend "$C1" >"$FAKE/fail-start"
printf '\n' >>"$FAKE/fail-start"
printf '%s\n' "$STATE/PAUSADO" >"$FAKE/pause-during-start"
poll comprobar
expect_refused "the start fails while a person pauses" "previous version"
same "prechecks, start, and the previous version again" "$(calls desplegar)" 3
grep -q -E " commit=$C0 resultado=restaurado " "$STATE/despliegues.log" || fail "the restoration is not in the record"
pass "the record has the restoration"
same "it stays paused, with the reason of the person" "$(cat "$STATE/PAUSADO")" "paused by a person"

step "The record has one line for each result"
setup
C1=$(new_commit "C1")
green "$C1"
printf 'curl: (7) first line\nsecond "line"\n' >"$FAKE/attestations-error"
poll comprobar
expect_refused "the attestations API fails with a message of two lines" "attestations"
untouched "API error"
same "the record has one line" "$(wc -l <"$STATE/despliegues.log" | tr -d ' ')" 1
grep -q -E "^[0-9TZ:-]+ commit=$C1 resultado=rechazado detalle=\"[^\"]*\"$" "$STATE/despliegues.log" ||
    fail "the line of the record is not date, commit, result and one quoted text: $(cat "$STATE/despliegues.log")"
pass "and the line is date, commit, result and one quoted text"

step "pausar, reanudar and estado"
setup
C1=$(new_commit "C1")
green "$C1"
poll pausar "mantenimiento del servidor"
expect_ok "pausar"
# The pause file may belong to the other user of the group: the service pauses itself, the administrator pauses.
chmod 444 "$STATE/PAUSADO"
poll pausar "mantenimiento del servidor"
expect_ok "pausar again, over a pause file it cannot write to"
poll reanudar --dry-run
same "reanudar with an argument is refused" "$CODE" 2
[[ -e "$STATE/PAUSADO" ]] || fail "reanudar with an argument it does not know removed the pause"
pass "and it is still paused"
poll estado --todo
same "estado with an argument is refused" "$CODE" 2
poll estado
expect_ok "estado"
expect_output "estado shows the deployed commit" "$C0"
expect_output "estado says it is paused" "paused:"
expect_output "estado shows the reason" "mantenimiento del servidor"
poll comprobar
expect_ok "comprobar while paused"
untouched "paused"
same "it did not ask the API" "$(calls curl)" 0
poll reanudar
expect_ok "reanudar"
poll estado
expect_output "estado says it is not paused" "paused:          no"
poll comprobar
expect_ok "comprobar after reanudar"
same "it deploys" "$(deployed)" "$C1"
poll estado
expect_output "estado shows the new commit" "$C1"
expect_output "estado shows the backend image" "$(image_ref backend "$C1")"
expect_output "estado shows the last deployments" "resultado=ok"

step "reanudar lets a failed commit be tried again"
setup
C1=$(new_commit "C1")
green "$C1"
image_ref backend "$C1" >"$FAKE/fail-start"
printf '\n' >>"$FAKE/fail-start"
poll comprobar
: >"$FAKE/fail-start"
poll reanudar
expect_ok "reanudar"
poll comprobar
expect_ok "comprobar"
same "the commit is deployed" "$(deployed)" "$C1"

step "--dry-run"
setup
C1=$(new_commit "C1")
green "$C1"
poll comprobar --dry-run
expect_ok "comprobar --dry-run"
expect_output "it says what it would deploy" "$(image_ref backend "$C1")"
untouched "dry run"
[[ ! -e "$STATE/despliegues.log" ]] || fail "a dry run wrote the record"
pass "it wrote no record"
rm "$FAKE/registry/dentasoft-frontend/$C1"
poll comprobar --dry-run
expect_refused "a dry run of a commit without its frontend image" "frontend image"
[[ ! -e "$STATE/despliegues.log" && ! -e "$STATE/ultimo-aviso" ]] || fail "a refused dry run wrote in the state"
pass "refused, it wrote nothing in the state either"
# Right after the installation the automatic deployment is paused: a dry run changes nothing, so it still checks.
green "$C1"
poll pausar "recién instalado"
poll comprobar --dry-run
expect_ok "comprobar --dry-run while paused"
expect_output "the reason of the pause keeps its accents" "recién instalado"
expect_output "paused, it still says what it would deploy" "$(image_ref backend "$C1")"
untouched "dry run while paused"
[[ -e "$STATE/PAUSADO" ]] || fail "the dry run removed the pause"
pass "and it is still paused"

step "One deployment at a time"
setup
C1=$(new_commit "C1")
green "$C1"
# --close: only flock holds the lock, so it is released when flock is killed.
flock --close "$CLONE/infra/.env.staging.lock" sleep 30 &
HOLDER=$!
for _ in $(seq 1 50); do
    [[ ! -e "$CLONE/infra/.env.staging.lock" ]] || break
    sleep 0.1
done
sleep 0.5
poll comprobar
expect_ok "another deployment holds the lock"
expect_output "it says so" "Another deployment is running"
untouched "lock held"
same "it did not ask the API" "$(calls curl)" 0
kill "$HOLDER"
wait "$HOLDER" 2>/dev/null || true
poll comprobar
expect_ok "the lock is free again"
same "it deploys" "$(deployed)" "$C1"

step "The first run after the installation"
setup
# The installer leaves the clone at a commit of main that has the script, newer than what is deployed.
C1=$(new_commit "C1")
green "$C1"
git -C "$CLONE" fetch -q origin main
git -C "$CLONE" switch -q --detach "$C1"
poll comprobar
expect_ok "the clone is ahead of the deployed commit"
same "the commit of the clone is deployed" "$(deployed)" "$C1"

step "Rotation of the record"
setup
EXTRA_ENV=(DENTASOFT_DEPLOY_LOG_MAX_BYTES=200)
for n in 1 2 3 4 5 6 7 8; do
    COMMIT=$(new_commit "R$n")
    green "$COMMIT"
    poll comprobar
    [[ "$CODE" -eq 0 ]] || fail "deployment $n of the rotation test failed"
done
EXTRA_ENV=(LC_ALL=C)
[[ -f "$STATE/despliegues.log.1" ]] || fail "the record was not rotated"
pass "the record is rotated when it grows"
[[ ! -e "$STATE/despliegues.log.6" ]] || fail "more than five old records are kept"
[[ "$(find "$STATE" -name 'despliegues.log*' | wc -l)" -le 6 ]] || fail "more than five old records are kept"
pass "at most five old records are kept"
[[ "$(cat "$STATE"/despliegues.log* | grep -c ' resultado=ok ')" -ge 6 ]] || fail "recent deployments were lost in the rotation"
pass "the recent deployments are still in the records"

printf '\n%d checks passed.\n' "$PASSED"
