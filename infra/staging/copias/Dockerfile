# Tools of the backups of the test environment (M03-T06, ADR 0025): `age`, on top of the PostgreSQL image the
# environment already runs, which brings bash, tar and sha256sum. Built on the machine that uses it by
# copias-comun.sh (`ensure_tools_image`); it is never pushed to a registry.
#
# Everything is pinned: the base by digest (staging/imagenes.env) and `age` by version and SHA-256, which Docker
# checks before it uses the download. To update `age`, change both values together; take the sum from the release:
#   gh api repos/FiloSottile/age/releases/tags/v<version> --jq '.assets[] | "\(.name) \(.digest)"'
# linux/amd64 only, like the server and the CI.
ARG POSTGRES_IMAGE
FROM ${POSTGRES_IMAGE} AS descarga
ARG AGE_VERSION=1.3.2
ARG AGE_SHA256=cbe24006683f8eb669266162894b9a522a1af52f2665fbc63a4bb032ed26ac10
ADD --checksum=sha256:${AGE_SHA256} \
    https://github.com/FiloSottile/age/releases/download/v${AGE_VERSION}/age-v${AGE_VERSION}-linux-amd64.tar.gz \
    /tmp/age.tar.gz
RUN tar --extract --gzip --file /tmp/age.tar.gz --directory /tmp

FROM ${POSTGRES_IMAGE}
COPY --from=descarga --chown=root:root --chmod=755 /tmp/age/age /tmp/age/age-keygen /usr/local/bin/
# Not a database: no entrypoint, no volume in use, and an unprivileged user unless the caller asks for another.
ENTRYPOINT []
CMD ["age", "--version"]
USER 65534:65534
