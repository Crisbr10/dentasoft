#!/bin/sh
# Entrypoint of the frontend image. Checks the public URLs the container was given and hands them to Caddy, which
# answers /config.json and the Content-Security-Policy header with them (docker/Caddyfile). No domain is written in
# the image (ADR 0006).
#
#   DENTASOFT_URLS_API    base URL of the API
#   DENTASOFT_URLS_AUTH            URL of Keycloak
#   DENTASOFT_S3_PUBLIC_ENDPOINT   URL documents are downloaded from (ADR 0034): the document viewer's images and PDFs
#
# All three must be https URLs without credentials, query string or fragment, with a hostname made of lowercase letters,
# digits, dots and hyphens: the same rule as scripts/runtime-config.mjs. The values end up inside a JSON document and
# a response header, so anything else stops the container instead of being served. Messages name the variable and
# never repeat its value.
set -eu

# scheme, hostname, optional port, optional path of unreserved characters, optional trailing slashes.
readonly URL_PATTERN='^https://[a-z0-9-]+(\.[a-z0-9-]+)*(:[0-9]{1,5})?(/[A-Za-z0-9._~-]+)*/*$'

FAILED=0

# checked_url <variable>: prints the URL without trailing slashes, or reports the variable and prints nothing.
checked_url() {
    name=$1
    value=$(printenv "$name" || true)
    if [ -z "$value" ]; then
        echo "ERROR: $name is not set" >&2
        return 1
    fi
    # grep works line by line: a value with a line break could pass with only its first line valid.
    if [ "$(printf '%s' "$value" | wc -l)" -ne 0 ] || ! printf '%s\n' "$value" | grep -Eqx -e "$URL_PATTERN"; then
        echo "ERROR: $name must be an https URL with a hostname of lowercase letters, digits, dots and hyphens," \
            "without credentials, query string or fragment" >&2
        return 1
    fi
    printf '%s' "$value" | sed -E 's#/+$##'
}

origin_of() {
    printf '%s' "$1" | sed -E 's#^(https://[^/]+).*$#\1#'
}

API_URL=$(checked_url DENTASOFT_URLS_API) || FAILED=1
AUTH_URL=$(checked_url DENTASOFT_URLS_AUTH) || FAILED=1
STORAGE_URL=$(checked_url DENTASOFT_S3_PUBLIC_ENDPOINT) || FAILED=1
if [ "$FAILED" -ne 0 ]; then
    echo "The frontend does not start without the three URLs. See frontend/README.md, section \"Imagen de contenedor\"." >&2
    exit 1
fi

API_ORIGIN=$(origin_of "$API_URL")
AUTH_ORIGIN=$(origin_of "$AUTH_URL")
if [ "$API_ORIGIN" = "$AUTH_ORIGIN" ]; then
    CONNECT_SRC=$API_ORIGIN
else
    CONNECT_SRC="$API_ORIGIN $AUTH_ORIGIN"
fi

# Read by docker/Caddyfile when Caddy loads it.
export DENTASOFT_CONFIG_API_URL="$API_URL"
export DENTASOFT_CONFIG_AUTH_URL="$AUTH_URL"
export DENTASOFT_CONFIG_STORAGE_URL="$STORAGE_URL"
export DENTASOFT_CSP_CONNECT_SRC="$CONNECT_SRC"
# Only img-src and frame-src: the document viewer. Never connect-src.
# Assigned apart from the export, so a failure of origin_of stops the container (SC2155).
STORAGE_ORIGIN=$(origin_of "$STORAGE_URL")
export DENTASOFT_CSP_STORAGE_SRC="$STORAGE_ORIGIN"

exec caddy run --config /etc/caddy/Caddyfile --adapter caddyfile
