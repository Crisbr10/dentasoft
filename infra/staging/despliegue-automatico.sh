#!/usr/bin/env bash
# Automatic deployment of the test environment on the home server (M03-T04, ADR 0023).
# Documentation: docs/operaciones/entorno-de-pruebas.md.
#
# A systemd timer runs `comprobar` every few minutes, as a user of its own (infra/staging/instalar-despliegue.sh).
# The server asks GitHub; nothing on the server listens, and no credential of GitHub is needed or used: the
# repository, its checks, its attestations and its images are public.
#
#   1. Fetches main. If it has not moved, it ends without asking the API anything.
#   2. Takes the last commit of main whose `ci-ok` check passed. It must descend from the deployed one.
#   3. Pulls the backend and frontend images of that commit and verifies, with cosign, that each digest has a
#      provenance attestation signed by the CI workflow of this repository, on refs/heads/main, at that commit.
#   4. Moves the clone to that exact commit and checks that it is there, with no local changes, before it runs
#      anything from it.
#   5. Runs desplegar.sh with both images pinned by the digest it verified: first --dry-run, then for real.
#
# When something fails before the start (the CI, an attestation, an image, the prechecks), nothing changes and the
# clone goes back to the commit it was at. When the start fails, the previous version is started again, once, and
# that commit is not tried again. When that fails too, the automatic deployment pauses itself.
#
# It never shows or records a value of .env.staging: it does not read that file. The record holds dates, commits,
# image digests and fixed texts.
#
# The user that runs it is in the group docker, which is equivalent to root on the server: being a user of its own
# keeps its files apart and limits accidents, it is not a security boundary. What protects the server is that
# nothing comes in, that there is no credential, and that only what the CI built from main is started.
#
# Settings, from the environment or, when they are not set, from /etc/dentasoft-deploy/despliegue.env:
#   DENTASOFT_DEPLOY_REPOSITORY   <owner>/<repository> on GitHub. The identity that must have signed the images
#                                 comes from it.
#   DENTASOFT_DEPLOY_STATE        directory of the state: desplegado, PAUSADO, fallido, despliegues.log.
#
# Usage:
#   bash despliegue-automatico.sh comprobar [--dry-run]   deploys what is new; --dry-run only says what it would deploy
#   bash despliegue-automatico.sh estado                  deployed version, whether it is paused, last deployments
#   bash despliegue-automatico.sh pausar [reason]         comprobar does nothing until reanudar
#   bash despliegue-automatico.sh reanudar                removes the pause and the mark of a failed commit
set -euo pipefail
# The output of git and docker is parsed: it must not be translated.
export LC_ALL=C LANG=C
# Whatever umask the service starts with: Compose mounts files of the clone (the proxy's configuration, the realm,
# the scripts of the database) into containers that run as other users, so what git checks out must be readable
# by them. The files of the state hold no secret, and their directory is closed to other users.
umask 022

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
INFRA=$(cd "$HERE/.." && pwd)
readonly INFRA
CLONE=$(cd "$HERE/../.." && pwd)
readonly CLONE
readonly SETTINGS=/etc/dentasoft-deploy/despliegue.env
readonly PROJECT=dentasoft-staging
readonly BRANCH=main
readonly CHECK=ci-ok
readonly WORKFLOW=.github/workflows/ci.yml
readonly ISSUER=https://token.actions.githubusercontent.com
readonly API=https://api.github.com
readonly REGISTRY=ghcr.io
# The same lock as desplegar.sh takes for the default secrets file: one deployment at a time.
readonly LOCK_FILE="$INFRA/.env.staging.lock"
readonly COMMIT_PATTERN='^[0-9a-f]{40}$'
readonly DIGEST_PATTERN='^sha256:[0-9a-f]{64}$'
readonly REPOSITORY_PATTERN='^[A-Za-z0-9][A-Za-z0-9-]*/[A-Za-z0-9._-]+$'
readonly PINNED_TOOL_PATTERN='^[^:@[:space:]]+:[^:@[:space:]]+@sha256:[0-9a-f]{64}$'
# How far back it looks for a green commit, and how many old records it keeps.
readonly MAX_CANDIDATES=20
readonly LOG_KEEP=5

REPOSITORY=""
STATE=""
WORK=""
COSIGN_IMAGE=""
DRY_RUN=0

usage() {
    cat <<'EOF'
Usage:
  bash despliegue-automatico.sh comprobar [--dry-run]
  bash despliegue-automatico.sh estado
  bash despliegue-automatico.sh pausar [reason]
  bash despliegue-automatico.sh reanudar

  comprobar   deploys the last commit of main whose ci-ok passed and whose images the CI attested, if it is new.
              With --dry-run it verifies the same and says what it would deploy. It deploys nothing and writes
              nothing in the state, and it checks even while paused.
  estado      shows the deployed version, whether the automatic deployment is paused and the last deployments.
  pausar      comprobar does nothing until reanudar. The reason is shown by estado.
  reanudar    removes the pause and lets a commit whose deployment failed be tried again.
EOF
}

die() {
    echo "ERROR: $*" >&2
    exit 1
}
say() { echo "$*"; }
now() { date -u +%Y-%m-%dT%H:%M:%SZ; }

# setting <name>: its value in the environment or, when it is not set there, in the settings file, read as text.
setting() {
    local value=${!1:-}
    if [[ -z "$value" && -r "$SETTINGS" ]]; then
        value=$(sed -n -e "s/^$1=//p" "$SETTINGS" | tail -n 1)
    fi
    printf '%s' "$value"
}

# state_value <file> <name>: the value of a NAME=value line of a file of the state.
state_value() {
    [[ -f "$1" ]] || return 0
    sed -n -e "s/^$2=//p" "$1" | tail -n 1
}

load_settings() {
    REPOSITORY=$(setting DENTASOFT_DEPLOY_REPOSITORY)
    STATE=$(setting DENTASOFT_DEPLOY_STATE)
    [[ -n "$STATE" && -d "$STATE" ]] ||
        die "DENTASOFT_DEPLOY_STATE must name the directory of the state (the installer creates it and writes $SETTINGS)."
    STATE=$(cd "$STATE" && pwd)
}

# The record: one line per deployment or refusal, with the date, the commit, the result and a fixed text. Rotated
# here, so everything this user writes stays in its own directory.
rotate_record() {
    local record="$STATE/despliegues.log" limit=${DENTASOFT_DEPLOY_LOG_MAX_BYTES:-262144} n
    [[ -f "$record" && "$(stat -c %s "$record")" -ge "$limit" ]] || return 0
    rm -f "$record.$LOG_KEEP"
    for ((n = LOG_KEEP - 1; n >= 1; n--)); do
        [[ ! -f "$record.$n" ]] || mv "$record.$n" "$record.$((n + 1))"
    done
    mv "$record" "$record.1"
}

# one_line <text>: the text in one line, without control characters or double quotes, whatever a tool printed in
# it. Letters with accents are kept.
one_line() {
    printf '%s' "$1" | tr '\000-\037\177' ' ' | tr '"' "'" | cut -c 1-300
}

# record <commit> <result> <detail>: resultado is ok, rechazado, fallo, restaurado or pausado.
record() {
    local line
    line="$(now) commit=$1 resultado=$2 detalle=\"$(one_line "$3")\""
    rotate_record
    printf '%s\n' "$line" >>"$STATE/despliegues.log"
    say "$line"
}

# refuse <commit> <detail>: something keeps this commit from being deployed and nothing was changed. The timer
# will find the same again: it is recorded once, and shown every time. A dry run only says it.
refuse() {
    local detail notice
    detail=$(one_line "$2")
    notice="$1 $detail"
    if [[ "$DRY_RUN" -eq 1 ]]; then
        say "Dry run: commit $1 would not be deployed: $detail. Nothing was changed."
    elif [[ "$(cat "$STATE/ultimo-aviso" 2>/dev/null || true)" == "$notice" ]]; then
        say "Not deployed, as before: $detail (commit $1)."
    else
        record "$1" rechazado "$detail"
        printf '%s\n' "$notice" >"$STATE/ultimo-aviso"
    fi
}

# write_pause <reason>: through a new file and a rename. The pause file may belong to the other user of the group
# (the service pauses itself, the administrator pauses by hand): neither can write to the file of the other, and
# both can replace it, because the directory is of the group.
write_pause() {
    local new
    new=$(mktemp "$STATE/.pausa.XXXXXX")
    printf '%s\n' "$1" >"$new"
    chmod 644 "$new"
    mv -f "$new" "$STATE/PAUSADO"
}

pause() {
    write_pause "$1"
    record "$2" pausado "$1"
    say "The automatic deployment paused itself: $1. Look at the environment, then: bash $0 reanudar"
}

# http_get <url> <file>: writes the body to the file and prints the status code. No redirects are followed.
http_get() {
    curl --silent --show-error --max-time 30 --retry 2 --header "Accept: application/vnd.github+json" \
        --header "X-GitHub-Api-Version: 2022-11-28" --output "$2" --write-out '%{http_code}' "$1"
}

# ci_state <commit>: green, waiting or red, from the ci-ok check runs GitHub Actions created for the commit.
ci_state() {
    local body="$WORK/checks.json" code
    code=$(http_get "$API/repos/$REPOSITORY/commits/$1/check-runs?check_name=$CHECK&per_page=100" "$body") || code=000
    if [[ "$code" != 200 ]]; then
        echo "the GitHub API did not answer for the checks of $1 (HTTP $code)" >&2
        return 1
    fi
    # shellcheck disable=SC2016  # $name is jq's
    jq -r --arg name "$CHECK" '
        [.check_runs[] | select(.name == $name and .app.slug == "github-actions")] as $runs
        | if ($runs | length) == 0 then "waiting"
          elif all($runs[]; .status == "completed" and .conclusion == "success") then "green"
          elif any($runs[]; .status != "completed") then "waiting"
          else "red" end' "$body" 2>/dev/null || {
        echo "the GitHub API gave an answer that is not the list of checks of $1" >&2
        return 1
    }
}

# running_image <service>: the image of the container of the environment that runs the service, pinned by its
# digest; nothing when no container runs it or its image cannot be pinned. It is what the environment goes back to
# when a start fails, and going back must never ask the registry what a tag is now.
#   - A container this script started was created from <name>:<commit>@sha256:<digest>, the digest it verified.
#     (`docker ps` may show that image without its digest: the container itself is asked.)
#   - A container started by hand from a tag is pinned to the digest of the local image it really runs.
running_image() {
    local container image repository entry
    container=$(docker ps --quiet --filter "label=com.docker.compose.project=$PROJECT" \
        --filter "label=com.docker.compose.service=$1" | head -n 1)
    [[ -n "$container" ]] || return 0
    image=$(docker inspect --format '{{.Config.Image}}' "$container" 2>/dev/null) || return 0
    if [[ "${image##*@}" =~ $DIGEST_PATTERN ]]; then
        printf '%s\n' "$image"
        return 0
    fi
    repository=$image
    [[ "${image##*/}" != *:* ]] || repository=${image%:*}
    while read -r entry; do
        if [[ "$entry" == "$repository@"* && "${entry##*@}" =~ $DIGEST_PATTERN ]]; then
            printf '%s@%s\n' "$image" "${entry##*@}"
            return 0
        fi
    done < <(docker image inspect --format '{{range .RepoDigests}}{{println .}}{{end}}' \
        "$(docker inspect --format '{{.Image}}' "$container" 2>/dev/null)" 2>/dev/null)
}

# resolve_image <backend|frontend> <commit>: pulls the image the CI tagged with the commit and prints it pinned by
# the digest the registry gave for that tag: <name>:<commit>@sha256:<digest>.
resolve_image() {
    local owner=${REPOSITORY%%/*} name digest
    name="$REGISTRY/${owner,,}/dentasoft-$1"
    if ! docker pull "$name:$2" >"$WORK/pull.out" 2>&1; then
        echo "the $1 image of the commit is not in the registry, or it could not be pulled" >&2
        return 1
    fi
    digest=$(sed -n -e 's/^Digest: //p' "$WORK/pull.out" | tail -n 1)
    if [[ ! "$digest" =~ $DIGEST_PATTERN ]]; then
        echo "docker did not report the digest of the $1 image" >&2
        return 1
    fi
    printf '%s:%s@%s\n' "$name" "$2" "$digest"
}

# verify_image <backend|frontend> <name:commit@digest> <commit>: the digest has a provenance attestation signed by
# the CI workflow of the repository, on the branch, at the commit. The identity, the issuer and the commit are
# compared exactly: no regular expression. The bundle comes from the public API of GitHub and is only data: cosign
# checks its signature, its certificate and the transparency log against the trust root of Sigstore.
verify_image() {
    local digest=${2##*@} identity code count n bundle="$WORK/bundle.json"
    identity="https://github.com/$REPOSITORY/$WORKFLOW@refs/heads/$BRANCH"
    code=$(http_get "$API/repos/$REPOSITORY/attestations/$digest?per_page=30" "$WORK/attestations.json") || code=000
    case $code in
        200) ;;
        404)
            echo "the $1 image has no attestation: the CI of main did not attest this digest" >&2
            return 1
            ;;
        *)
            echo "the GitHub API did not answer for the attestations of the $1 image (HTTP $code)" >&2
            return 1
            ;;
    esac
    count=$(jq -r '.attestations | length' "$WORK/attestations.json" 2>/dev/null) || count=0
    for ((n = 0; n < count; n++)); do
        jq -c ".attestations[$n].bundle" "$WORK/attestations.json" >"$bundle"
        # The container of cosign runs as another user and reads the bundle through the mount.
        chmod 644 "$bundle"
        if docker run --rm --read-only --cap-drop ALL --security-opt no-new-privileges:true \
            --tmpfs /tmp:size=64m -e HOME=/tmp -e TUF_ROOT=/tmp/sigstore -v "$bundle:/bundle.json:ro" \
            "$COSIGN_IMAGE" verify-blob-attestation --bundle /bundle.json --type slsaprovenance1 \
            --digestAlg sha256 --digest "${digest#sha256:}" --certificate-identity "$identity" \
            --certificate-oidc-issuer "$ISSUER" --certificate-github-workflow-sha "$3" \
            >/dev/null 2>"$WORK/cosign.err"; then
            return 0
        fi
    done
    echo "the $1 image has no attestation signed by $identity at the commit (cosign rejected $count)" >&2
    return 1
}

# at_commit <commit>: the clone is exactly there, with no local changes (ignored files do not count).
at_commit() {
    [[ "$(git -C "$CLONE" rev-parse HEAD)" == "$1" && -z "$(git -C "$CLONE" status --porcelain)" ]]
}

# restore_clone <commit>: back to the commit the clone was at. Nothing is discarded: when the clone cannot be
# left exactly there, the automatic deployment pauses itself, a person looks at it, and this fails.
restore_clone() {
    git -C "$CLONE" switch --quiet --detach "$1" 2>/dev/null || true
    ! at_commit "$1" || return 0
    pause "the clone could not be left at the commit it was at" "$1"
    return 1
}

cmd_estado() {
    local commit failed
    load_settings
    commit=$(state_value "$STATE/desplegado" COMMIT)
    failed=$(cat "$STATE/fallido" 2>/dev/null || true)
    say "Automatic deployment of the test environment"
    printf '  %-16s %s\n' "deployed commit:" "${commit:-unknown}"
    printf '  %-16s %s\n' "deployed on:" "$(state_value "$STATE/desplegado" FECHA)"
    printf '  %-16s %s\n' "backend image:" "$(state_value "$STATE/desplegado" BACKEND)"
    printf '  %-16s %s\n' "frontend image:" "$(state_value "$STATE/desplegado" FRONTEND)"
    if [[ -e "$STATE/PAUSADO" ]]; then
        printf '  %-16s %s\n' "paused:" "yes: $(head -n 1 "$STATE/PAUSADO")"
    else
        printf '  %-16s %s\n' "paused:" "no"
    fi
    printf '  %-16s %s\n' "failed commit:" "${failed:-none}"
    say "  last deployments:"
    if [[ -f "$STATE/despliegues.log" ]]; then
        tail -n 5 "$STATE/despliegues.log" | sed 's/^/    /'
    else
        say "    none yet"
    fi
}

cmd_pausar() {
    local reason
    load_settings
    # One line without control characters, whatever is passed.
    reason=$(printf '%s' "${*:-paused by $(id -un)}" | tr '\000-\037\177' ' ' | cut -c 1-200)
    write_pause "$reason"
    say "Paused: $reason. comprobar does nothing until: bash $0 reanudar"
}

cmd_reanudar() {
    load_settings
    rm -f "$STATE/PAUSADO" "$STATE/fallido" "$STATE/ultimo-aviso"
    say "Resumed: the next run of the timer deploys what is new."
}

cmd_comprobar() {
    local head deployed tip failed commit candidate="" state backend frontend
    local previous_backend previous_frontend

    DRY_RUN=$1
    [[ "$EUID" -ne 0 ]] || die "run it as the user of the automatic deployment, never as root."
    for tool in git curl jq docker flock; do
        command -v "$tool" >/dev/null || die "$tool is required."
    done
    load_settings
    [[ "$REPOSITORY" =~ $REPOSITORY_PATTERN ]] ||
        die "DENTASOFT_DEPLOY_REPOSITORY must be <owner>/<repository> (the installer writes it in $SETTINGS)."
    [[ -O "$CLONE" && -w "$STATE" ]] ||
        die "this clone or the state directory belongs to another user: comprobar runs as their owner."
    COSIGN_IMAGE=$(sed -n -e 's/^COSIGN_IMAGE=//p' "$HERE/imagenes.env" | tail -n 1)
    [[ "$COSIGN_IMAGE" =~ $PINNED_TOOL_PATTERN && "$COSIGN_IMAGE" != *:latest@* ]] ||
        die "COSIGN_IMAGE in imagenes.env must be pinned as <image>:<tag>@sha256:<digest>."

    if [[ -e "$STATE/PAUSADO" && "$DRY_RUN" -eq 1 ]]; then
        # It changes nothing, so the pause does not hold it: after the installation, which leaves the automatic
        # deployment paused, it shows what the first run will do.
        say "Paused: $(head -n 1 "$STATE/PAUSADO"). A dry run changes nothing, so it checks anyway."
    elif [[ -e "$STATE/PAUSADO" ]]; then
        say "Paused: $(head -n 1 "$STATE/PAUSADO"). Nothing was checked. To resume: bash $0 reanudar"
        return 0
    fi

    # One deployment at a time, by the timer or by hand. The descriptor stays open until this script ends, and
    # desplegar.sh, which takes the same lock, recognises it.
    exec {DENTASOFT_DEPLOY_LOCK_FD}>>"$LOCK_FILE"
    export DENTASOFT_DEPLOY_LOCK_FD
    if ! flock --nonblock "$DENTASOFT_DEPLOY_LOCK_FD"; then
        say "Another deployment is running (it holds $LOCK_FILE). Nothing was checked."
        return 0
    fi

    deployed=$(state_value "$STATE/desplegado" COMMIT)
    [[ "$deployed" =~ $COMMIT_PATTERN ]] ||
        die "$STATE/desplegado does not name the deployed commit (COMMIT=<40 hexadecimal digits>). The installer writes it."
    head=$(git -C "$CLONE" rev-parse HEAD)
    if [[ -n "$(git -C "$CLONE" status --porcelain)" ]]; then
        refuse "$head" "the clone has local changes; nothing is deployed from it until they are gone"
        return 1
    fi

    if ! git -C "$CLONE" fetch --quiet --no-tags origin "+refs/heads/$BRANCH:refs/remotes/origin/$BRANCH"; then
        say "The repository could not be fetched. Nothing was changed; the next run tries again."
        return 1
    fi
    tip=$(git -C "$CLONE" rev-parse "refs/remotes/origin/$BRANCH")
    if [[ "$tip" == "$deployed" ]]; then
        say "Up to date: $deployed is deployed and is the last commit of $BRANCH."
        return 0
    fi
    if ! git -C "$CLONE" merge-base --is-ancestor "$deployed" "$tip" 2>/dev/null ||
        ! git -C "$CLONE" merge-base --is-ancestor "$head" "$tip"; then
        refuse "$tip" "$BRANCH does not descend from the deployed commit; it only moves forward"
        return 1
    fi

    # The last green commit, never older than the code this clone runs and never one that already failed here.
    # In the state directory, not in /tmp: Docker mounts a file of it into the container of cosign, and the /tmp
    # of the service is private. What an interrupted run left behind is removed: the lock says none is running.
    rm -rf "$STATE"/tmp.??????
    WORK=$(mktemp -d "$STATE/tmp.XXXXXX")
    trap 'rm -rf "$WORK"' EXIT
    failed=$(cat "$STATE/fallido" 2>/dev/null || true)
    while read -r commit; do
        [[ "$commit" != "$failed" ]] || break
        git -C "$CLONE" merge-base --is-ancestor "$head" "$commit" || break
        if ! state=$(ci_state "$commit" 2>"$WORK/error"); then
            say "Not checked: $(cat "$WORK/error"). Nothing was changed; the next run tries again."
            return 1
        fi
        if [[ "$state" == green ]]; then
            candidate=$commit
            break
        fi
    done < <(git -C "$CLONE" rev-list --first-parent --max-count="$MAX_CANDIDATES" "$deployed..$tip")
    if [[ -z "$candidate" ]]; then
        say "Nothing to deploy: no new commit of $BRANCH has $CHECK green yet${failed:+ (the deployment of $failed failed and is not tried again)}."
        return 0
    fi

    # What runs now, to go back to it. Read before anything changes.
    previous_backend=$(running_image app)
    previous_frontend=$(running_image frontend)

    if ! backend=$(resolve_image backend "$candidate" 2>"$WORK/error") ||
        ! frontend=$(resolve_image frontend "$candidate" 2>"$WORK/error") ||
        ! verify_image backend "$backend" "$candidate" 2>"$WORK/error" ||
        ! verify_image frontend "$frontend" "$candidate" 2>"$WORK/error"; then
        refuse "$candidate" "$(cat "$WORK/error")"
        return 1
    fi
    say "Verified: commit $candidate has $CHECK green and both images were attested by the CI of $BRANCH."

    if [[ "$DRY_RUN" -eq 1 ]]; then
        say "Dry run: it would deploy commit $candidate with"
        say "  backend   $backend"
        say "  frontend  $frontend"
        say "Nothing was changed."
        return 0
    fi

    # From here on the clone moves. Nothing of the repository is run until it is exactly at the verified commit.
    git -C "$CLONE" switch --quiet --detach "$candidate" 2>/dev/null || true
    if ! at_commit "$candidate"; then
        restore_clone "$head" || true
        refuse "$candidate" "the clone is not exactly at the verified commit; nothing of it was run"
        return 1
    fi

    if ! bash "$HERE/desplegar.sh" --backend "$backend" --frontend "$frontend" --dry-run; then
        restore_clone "$head" || true
        printf '%s\n' "$candidate" >"$STATE/fallido"
        record "$candidate" fallo "the prechecks of desplegar.sh failed; nothing was started"
        return 1
    fi

    if bash "$HERE/desplegar.sh" --backend "$backend" --frontend "$frontend"; then
        {
            printf 'COMMIT=%s\n' "$candidate"
            printf 'BACKEND=%s\n' "$backend"
            printf 'FRONTEND=%s\n' "$frontend"
            printf 'FECHA=%s\n' "$(now)"
        } >"$WORK/desplegado"
        mv "$WORK/desplegado" "$STATE/desplegado"
        rm -f "$STATE/fallido" "$STATE/ultimo-aviso"
        record "$candidate" ok "deployed"
        return 0
    fi

    # The start failed: this commit is not tried again, and the previous version is started once.
    printf '%s\n' "$candidate" >"$STATE/fallido"
    record "$candidate" fallo "the start failed; going back to the previous version"
    # Only a clone that could not be restored stops here. A pause a person made meanwhile does not: it holds the
    # next runs, and the environment still goes back.
    restore_clone "$head" || return 1
    if [[ -z "$previous_backend" || -z "$previous_frontend" ]]; then
        pause "the start failed and no previous version, pinned by its digest, was running to go back to" "$head"
        return 1
    fi
    if bash "$HERE/desplegar.sh" --backend "$previous_backend" --frontend "$previous_frontend"; then
        record "$head" restaurado "the previous version is running again"
        say "The start of $candidate failed and the previous version is running again. A migration of the database that the new version applied is not undone."
    else
        pause "the start failed and the previous version did not start either" "$head"
    fi
    return 1
}

# Everything is defined before anything runs, and the script ends inside main: moving the clone to another commit
# replaces this very file, and bash reads a script as it goes.
main() {
    local command=${1:-}
    [[ $# -eq 0 ]] || shift
    case $command in
        comprobar)
            if [[ $# -eq 0 ]]; then
                cmd_comprobar 0
            elif [[ $# -eq 1 && "$1" == --dry-run ]]; then
                cmd_comprobar 1
            else
                usage >&2
                exit 2
            fi
            ;;
        estado | reanudar)
            # They take no argument: one that is not understood is never ignored.
            if [[ $# -ne 0 ]]; then
                usage >&2
                exit 2
            fi
            if [[ "$command" == estado ]]; then
                cmd_estado
            else
                cmd_reanudar
            fi
            ;;
        pausar) cmd_pausar "$@" ;;
        -h | --help) usage ;;
        *)
            usage >&2
            exit 2
            ;;
    esac
    exit 0
}

main "$@"
