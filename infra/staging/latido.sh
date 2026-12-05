#!/usr/bin/env bash
# The heartbeat of the home server (M03-T06, ADR 0025): every minute it tells healthchecks.io that the server is
# up and that Uptime Kuma is healthy. Documentation: docs/operaciones/copias-y-monitorizacion.md.
#
# Uptime Kuma alerts when the API or Keycloak are down, but it runs on this same server: when the server is off,
# has no network or Uptime Kuma itself is down, nobody would say so. healthchecks.io does: it is outside, and it
# alerts when this signal stops arriving or says "fail".
#
# A systemd timer runs it (dentasoft-heartbeat.timer). It changes nothing, it never fails the unit, and it
# never shows the signal URL (/etc/dentasoft-copias/avisos.env, mode 600): see `signal` in copias-comun.sh.
#
# Usage: bash infra/staging/latido.sh
set -euo pipefail
export LC_ALL=C LANG=C

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
INFRA=$(dirname "$HERE")
readonly INFRA
# shellcheck source=infra/staging/copias-comun.sh
source "$HERE/copias-comun.sh"

readonly SIGNALS=${DENTASOFT_BACKUP_SIGNALS:-/etc/dentasoft-copias/avisos.env}

# The whole file is read before anything runs: a deployment that replaces it cannot change a run in progress.
main() {
    local container state
    load_signals "$SIGNALS"
    # Silent: this runs every minute, and a server without a heartbeat URL is a valid setup.
    [[ -n "$HC_HEARTBEAT" ]] || return 0
    container=$(docker ps --all --quiet --filter "label=com.docker.compose.project=$MONITOR_PROJECT" \
        --filter "label=com.docker.compose.service=$MONITOR_SERVICE" 2>/dev/null | head -n 1) || container=""
    state=missing
    [[ -z "$container" ]] || state=$(docker inspect --format \
        '{{.State.Status}}{{if .State.Paused}} paused{{end}}{{if .State.Health}} {{.State.Health.Status}}{{end}}' \
        "$container" 2>/dev/null) || state=unknown
    case "$state" in
        "running healthy" | "running starting")
            signal "$HC_HEARTBEAT"
            ;;
        *)
            echo "Uptime Kuma is not healthy ($state): the heartbeat says fail."
            signal "$HC_HEARTBEAT" /fail
            ;;
    esac
}

main "$@"
