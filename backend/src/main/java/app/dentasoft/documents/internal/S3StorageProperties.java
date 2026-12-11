package app.dentasoft.documents.internal;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * The S3-compatible storage of documents (M05-T01, ADR 0032). Changing provider is changing these variables, nothing
 * else.
 *
 * <p>Error messages name the variable and what is wrong with it, never its value. {@link #toString()} leaves out the
 * credentials.
 *
 * @param endpoint the URL of the S3 API the backend calls ({@code DENTASOFT_S3_ENDPOINT}). Empty: Amazon S3 of the
 *     region. Any other provider (SeaweedFS, Hetzner, OVHcloud): its URL
 * @param publicEndpoint the URL the browser reaches the same S3 API at ({@code DENTASOFT_S3_PUBLIC_ENDPOINT}), used
 *     only to sign download URLs: the host is part of the signature. Empty: {@code endpoint}
 * @param region the region ({@code DENTASOFT_S3_REGION})
 * @param bucket the private bucket of documents ({@code DENTASOFT_S3_BUCKET})
 * @param accessKey the access key ({@code DENTASOFT_S3_ACCESS_KEY})
 * @param secretKey the secret key ({@code DENTASOFT_S3_SECRET_KEY})
 * @param pathStyle whether the bucket goes in the path ({@code <endpoint>/<bucket>/<key>}) instead of the host name
 *     ({@code DENTASOFT_S3_PATH_STYLE}). SeaweedFS needs it
 * @param downloadUrlTtl how long a download URL works ({@code DENTASOFT_S3_DOWNLOAD_URL_TTL}), 2 minutes by default and at most 5
 * @param maxObjectSize the largest object accepted ({@code DENTASOFT_S3_MAX_OBJECT_SIZE}), at most 5 GB, the limit of
 *     a single S3 upload. Each kind of upload sets its own, lower limit
 */
@ConfigurationProperties("dentasoft.s3")
record S3StorageProperties(
        @Nullable String endpoint,
        @Nullable String publicEndpoint,
        @Nullable String region,
        @Nullable String bucket,
        @Nullable String accessKey,
        @Nullable String secretKey,
        @DefaultValue("true") boolean pathStyle,
        @DefaultValue("2m") Duration downloadUrlTtl,
        @DefaultValue("100MB") DataSize maxObjectSize) {

    /**
     * The longest download URL (ADR 0034). The relay of the test environment refuses a longer {@code X-Amz-Expires}
     * (infra/staging/Caddyfile.almacenamiento): raise both together.
     */
    static final Duration MAX_DOWNLOAD_URL_TTL = Duration.ofMinutes(5);

    static final DataSize MAX_SINGLE_UPLOAD = DataSize.ofGigabytes(5);

    S3StorageProperties {
        parseEndpoint(endpoint, "DENTASOFT_S3_ENDPOINT");
        parseEndpoint(publicEndpoint, "DENTASOFT_S3_PUBLIC_ENDPOINT");
        required(region, "dentasoft.s3.region", "DENTASOFT_S3_REGION");
        required(bucket, "dentasoft.s3.bucket", "DENTASOFT_S3_BUCKET");
        required(accessKey, "dentasoft.s3.access-key", "DENTASOFT_S3_ACCESS_KEY");
        required(secretKey, "dentasoft.s3.secret-key", "DENTASOFT_S3_SECRET_KEY"); // gitleaks:allow
        if (downloadUrlTtl.isNegative()
                || downloadUrlTtl.isZero()
                || downloadUrlTtl.compareTo(MAX_DOWNLOAD_URL_TTL) > 0) {
            throw new IllegalArgumentException(
                    "DENTASOFT_S3_DOWNLOAD_URL_TTL must be above zero and at most 5 minutes: download URLs are short-lived");
        }
        if (maxObjectSize.toBytes() <= 0 || maxObjectSize.compareTo(MAX_SINGLE_UPLOAD) > 0) {
            throw new IllegalArgumentException(
                    "DENTASOFT_S3_MAX_OBJECT_SIZE must be above zero and at most 5GB, the limit of a single S3 upload");
        }
    }

    /** The endpoint the backend calls, or empty for Amazon S3. */
    Optional<URI> endpointUri() {
        return Optional.ofNullable(parseEndpoint(endpoint, "DENTASOFT_S3_ENDPOINT"));
    }

    /** The endpoint download URLs are signed for: the public one, or else the one the backend calls. */
    Optional<URI> presignEndpointUri() {
        URI publicUri = parseEndpoint(publicEndpoint, "DENTASOFT_S3_PUBLIC_ENDPOINT");
        return publicUri != null ? Optional.of(publicUri) : endpointUri();
    }

    String requiredRegion() {
        return required(region, "dentasoft.s3.region", "DENTASOFT_S3_REGION");
    }

    String requiredBucket() {
        return required(bucket, "dentasoft.s3.bucket", "DENTASOFT_S3_BUCKET");
    }

    String requiredAccessKey() {
        return required(accessKey, "dentasoft.s3.access-key", "DENTASOFT_S3_ACCESS_KEY");
    }

    String requiredSecretKey() {
        return required(secretKey, "dentasoft.s3.secret-key", "DENTASOFT_S3_SECRET_KEY"); // gitleaks:allow
    }

    @Override
    public String toString() {
        return "S3StorageProperties[endpoint=" + endpoint + ", publicEndpoint=" + publicEndpoint + ", region=" + region
                + ", bucket=" + bucket + ", accessKey=<redacted>, secretKey=<redacted>, pathStyle=" + pathStyle
                + ", downloadUrlTtl=" + downloadUrlTtl + ", maxObjectSize=" + maxObjectSize + "]";
    }

    private static String required(@Nullable String value, String property, String variable) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    property + " is required: set the " + variable + " environment variable");
        }
        return value.strip();
    }

    private static @Nullable URI parseEndpoint(@Nullable String value, String variable) {
        if (value == null || value.isBlank()) {
            return null;
        }
        URI uri;
        try {
            uri = new URI(value.strip());
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(variable + " is not a valid URL");
        }
        boolean http = "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
        boolean bare = (uri.getRawPath() == null || uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()))
                && uri.getRawQuery() == null
                && uri.getRawFragment() == null
                && uri.getRawUserInfo() == null;
        if (!http || uri.getHost() == null || !bare) {
            throw new IllegalArgumentException(variable
                    + " must be an http or https URL with a host and nothing after it: no path, query or" + " user");
        }
        return uri;
    }
}
