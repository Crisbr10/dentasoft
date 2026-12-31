# Frontend image: Angular build, then Caddy serving the static files.
#   docker build -t dentasoft-frontend:local --build-context guia=docs/guia frontend
# The user guide is outside this folder: it comes in the build context `guia` (ADR 0046).
# Base images are pinned by tag and digest. Dependabot updates the digests:
# never replace them by hand with a floating tag such as `latest`.
#
# The image names no domain (ADR 0006). The API and Keycloak URLs are read when the container
# starts, from DENTASOFT_URLS_API and DENTASOFT_URLS_AUTH: docker/docker-entrypoint.sh checks
# them and Caddy answers /config.json and the Content-Security-Policy header with them. One
# image therefore serves any environment, unlike the Vercel build, which fixes them at build time.

# Replaced by --build-context guia=docs/guia. Without it there is no guide and the build fails, instead
# of looking for an image with this name in a registry.
FROM scratch AS guia

FROM node:24.23.0-bookworm-slim@sha256:f3690d9da7fcdea20facb2f14f08cbd0f6e442164d8b4bae44f11e850597b48f AS build
WORKDIR /build
ENV CI=true
# pnpm in the version of package.json (`packageManager`), and the dependencies in a layer of
# their own that only depends on the lockfile, so a code change reuses it.
COPY package.json pnpm-lock.yaml pnpm-workspace.yaml ./
RUN npm install --global --no-audit --no-fund "$(node -p "require('./package.json').packageManager")" \
    && pnpm install --frozen-lockfile
COPY angular.json tsconfig.json tsconfig.app.json ./
COPY public/ public/
COPY src/ src/
COPY scripts/guide/ scripts/guide/
# Where scripts/guide/build.mjs looks for it: next to the folder of the frontend.
COPY --from=guia . /docs/guia/
# `ng build`, not `pnpm build`: that one also writes config.json and the CSP <meta> from the
# variables of the build. Here both come from the variables of the container.
# Tests are not run here: `pnpm test` runs them before any image is built (locally and in CI).
RUN --network=none node scripts/guide/build.mjs && pnpm exec ng build \
    && test ! -e dist/dentasoft/browser/config.json

FROM caddy:2.11.9-alpine@sha256:003a97808e781aa9f7e75cc2f43d34d461099031faf5e20faefb9f61126836f0
# Unprivileged user with a fixed UID, no home directory and no login shell. The binary loses
# the file capability to bind low ports: it listens on 8080 and needs none. (The binary also
# starts with it in a container that drops every capability, because it is permitted only, not
# effective: the proxy of infra/compose.staging.yml runs the stock image that way.)
RUN setcap -r /usr/bin/caddy \
    && addgroup -S -g 10001 dentasoft \
    && adduser -S -D -H -u 10001 -G dentasoft -h /nonexistent -s /sbin/nologin dentasoft
# The files stay owned by root: the server cannot modify what it serves.
COPY docker/Caddyfile /etc/caddy/Caddyfile
COPY --chmod=0555 docker/docker-entrypoint.sh /usr/local/bin/docker-entrypoint.sh
COPY --from=build /build/dist/dentasoft/browser/ /srv/
# Caddy keeps nothing: no certificates and no saved configuration. /tmp is the only writable path.
ENV XDG_CONFIG_HOME=/tmp/caddy/config \
    XDG_DATA_HOME=/tmp/caddy/data
USER 10001:10001
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --start-period=10s --retries=6 \
    CMD ["wget", "-q", "-O", "/dev/null", "http://127.0.0.1:8080/healthz"]
# The entrypoint ends with `exec caddy`, so Caddy is PID 1 and receives SIGTERM.
ENTRYPOINT ["/usr/local/bin/docker-entrypoint.sh"]
