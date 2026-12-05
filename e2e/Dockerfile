# Image that runs the end-to-end tests: Playwright, Chromium and the tests themselves.
#   bash infra/e2e/stack.sh test
# It is built from the lockfile, so the browser always matches the version of @playwright/test:
# there is no Playwright image to keep in step by hand. The base image is pinned by tag and digest
# and Dependabot updates it: never replace it by hand with a floating tag such as `latest`.

FROM node:26.13.1-bookworm-slim@sha256:0042e17d232a87a2cd485be1da7900fca4d10a4ad11b29e9285da1d2e54798c9
WORKDIR /e2e
# Outside any home directory, so the user that runs the tests finds the browser root installed.
ENV PLAYWRIGHT_BROWSERS_PATH=/ms-playwright
# pnpm in the version of package.json (`packageManager`), and the dependencies in a layer of
# their own that only depends on the lockfile, so a change in the tests reuses it.
COPY package.json pnpm-lock.yaml pnpm-workspace.yaml ./
RUN npm install --global --no-audit --no-fund "$(node -p "require('./package.json').packageManager")" \
    && CI=true pnpm install --frozen-lockfile
# Chromium with the system libraries it needs, and certutil (libnss3-tools) for the entrypoint.
RUN apt-get update \
    && apt-get install --yes --no-install-recommends libnss3-tools \
    && node_modules/.bin/playwright install --with-deps chromium \
    && rm -rf /var/lib/apt/lists/*
COPY tsconfig.json playwright.config.ts ./
COPY support/ support/
COPY tests/ tests/
# A type error stops the build instead of surfacing halfway through a run.
RUN --network=none node_modules/.bin/tsc --noEmit
COPY --chmod=0555 docker-entrypoint.sh /usr/local/bin/docker-entrypoint.sh
# The tests stay owned by root. The user that runs them only writes the report and the traces
# here, and what must outlive one run (support/state.ts) in /var/lib/e2e, a volume of the stack.
RUN mkdir /var/lib/e2e \
    && chown node:node /e2e /var/lib/e2e
USER node
ENTRYPOINT ["/usr/local/bin/docker-entrypoint.sh"]
