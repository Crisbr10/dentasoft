#!/bin/sh
# Entrypoint of the tests image (Dockerfile). It makes Chromium trust the certificate authority of
# the stack's proxy and then runs Playwright with the arguments of the container.
#
# Chromium on Linux trusts the authorities of the user's NSS database, so the root certificate that
# infra/e2e/stack.sh copied out of the proxy's volume is added there. Certificates are checked as in
# any browser: nothing ignores an invalid one.
set -eu

readonly ROOT_CERTIFICATE=/run/e2e/caddy-root.crt
readonly DATABASE="sql:$HOME/.pki/nssdb"

if [ ! -s "$ROOT_CERTIFICATE" ]; then
    echo "The proxy's root certificate is not mounted at $ROOT_CERTIFICATE: run the tests with infra/e2e/stack.sh." >&2
    exit 1
fi
mkdir -p "$HOME/.pki/nssdb"
certutil -d "$DATABASE" -N --empty-password
# C: trusted to issue server certificates, and nothing else.
certutil -d "$DATABASE" -A -t "C,," -n dentasoft-e2e-proxy -i "$ROOT_CERTIFICATE"

# Node, for the requests a test sends to the API itself (page.request), trusts the same authority.
export NODE_EXTRA_CA_CERTS="$ROOT_CERTIFICATE"

# The captures of the user guide (support/guide.ts). The new ones are copied out by stack.sh.
mkdir -p guide-captures
cp -R /run/e2e/guide-captures/. guide-captures/

exec node_modules/.bin/playwright test "$@"
