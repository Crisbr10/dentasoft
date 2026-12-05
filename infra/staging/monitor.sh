#!/usr/bin/env bash
# Starts and stops Uptime Kuma, which watches the test environment and sends the alerts (M03-T06, ADR 0025).
# Documentation: docs/operaciones/copias-y-monitorizacion.md.
#
#   arrancar   Creates the project, copies Caddy's root certificate into it, starts it and checks, from inside
#              Uptime Kuma, that the frontend, the API and Keycloak answer with a certificate it trusts.
#   estado     Shows its container. Changes nothing.
#   parar      Stops it and keeps its data.
#
# No sudo: the user needs the group docker. It never touches the environment: it reads Caddy's root certificate
# from its volume (the public certificate only: the private key of the authority is never copied) and the public
# names from the proxy. The monitors and the alert channels are set up by hand in its interface, which is only
# on 127.0.0.1 (compose.monitor.yml).
#
# Usage, on the server, from infra/:
#   bash staging/monitor.sh arrancar | estado | parar
set -euo pipefail
export LC_ALL=C LANG=C
export MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL='*'

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
INFRA=$(dirname "$HERE")
readonly INFRA
# shellcheck source=infra/staging/copias-comun.sh
source "$HERE/copias-comun.sh"

# What Uptime Kuma should watch, as a browser sees it: the name of the variable of the proxy and the path.
readonly WATCHED=("DENTASOFT_URLS_APP /" "DENTASOFT_URLS_API /actuator/health/readiness"
    "DENTASOFT_URLS_AUTH /realms/dentasoft/.well-known/openid-configuration")

usage() {
    cat <<'USAGE'
Usage: bash infra/staging/monitor.sh arrancar | estado | parar

  arrancar   start Uptime Kuma (127.0.0.1 only) and check it reaches the environment
  estado     show its container
  parar      stop it; its data is kept
USAGE
}

compose() {
    (cd "$INFRA" && docker compose --project-name "$MONITOR_PROJECT" --env-file staging/imagenes.env \
        --file compose.monitor.yml "$@")
}

# The URLs to watch, one per line, from the environment of the running proxy. Nothing when it is not running.
watched_urls() {
    local proxy entry name path base
    proxy=$(container_of "$PROJECT" proxy)
    [[ -n "$proxy" ]] || return 0
    for entry in "${WATCHED[@]}"; do
        read -r name path <<<"$entry"
        base=$(docker inspect --format '{{range .Config.Env}}{{println .}}{{end}}' "$proxy" | sed -n "s/^$name=//p")
        if [[ "$base" == https://* ]]; then echo "${base%/}$path"; fi
    done
}

arrancar() {
    local container url failed=0
    docker volume inspect "$CADDY_VOLUME" >/dev/null 2>&1 || die "the volume $CADDY_VOLUME does not exist: start the environment first."
    ensure_tools_image
    compose create --quiet-pull >/dev/null 2>&1 || die "the project could not be created (is UPTIME_KUMA_IMAGE in staging/imagenes.env?)."
    # Only the public certificate crosses from one volume to the other.
    docker run "${SANDBOX[@]}" --user 0:0 --cap-add DAC_READ_SEARCH \
        --volume "$CADDY_VOLUME:/origen:ro" --volume "${MONITOR_PROJECT}_ca:/ca" "$TOOLS_IMAGE" \
        bash -c 'install -m 644 "/origen/$1" /ca/root.crt' ca "$CA_CERTIFICATE" 2>/dev/null ||
        die "Caddy's root certificate could not be copied from $CADDY_VOLUME."
    compose up --detach --wait >/dev/null 2>&1 || die "Uptime Kuma did not start. Look at: docker logs \$(docker ps -a -q --filter name=uptime-kuma)"
    container=$(container_of "$MONITOR_PROJECT" "$MONITOR_SERVICE")
    echo "Uptime Kuma is running, on $(docker port "$container" 3001/tcp | head -n 1) of the server only."
    echo
    echo "What it sees of the environment (certificates checked against Caddy's authority):"
    while IFS= read -r url; do
        # A new process: Node reads NODE_EXTRA_CA_CERTS when it starts, like Uptime Kuma did.
        if docker exec "$container" node -e '
            fetch(process.argv[1], { signal: AbortSignal.timeout(10000) })
                .then((r) => process.exit(r.ok ? 0 : 1), () => process.exit(1))' "$url" 2>/dev/null; then
            echo "  ok      $url"
        else
            echo "  FAILED  $url"
            failed=1
        fi
    done < <(watched_urls)
    if [[ -z "$(container_of "$PROJECT" proxy)" ]]; then
        echo "  (the proxy of $PROJECT is not running: nothing to check)"
    elif [[ -z "$(watched_urls)" ]]; then
        # Saying nothing here would pass for a check that went well.
        die "the proxy of $PROJECT does not say its https URLs (DENTASOFT_URLS_*): nothing could be checked."
    fi
    [[ "$failed" -eq 0 ]] || die "Uptime Kuma does not reach the environment: its monitors would fail."
}

estado() {
    compose ps --all
}

parar() {
    compose down >/dev/null 2>&1 || die "Uptime Kuma could not be stopped."
    echo "Uptime Kuma is stopped. Its data is kept in the volume ${MONITOR_PROJECT}_uptime-kuma-data."
}

[[ $# -eq 1 ]] || { usage >&2; exit 2; }
command -v docker >/dev/null || die "docker is required."
case "$1" in
    arrancar) arrancar ;;
    estado) estado ;;
    parar) parar ;;
    -h | --help) usage ;;
    *)
        usage >&2
        exit 2
        ;;
esac
