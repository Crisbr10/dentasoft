package es.crisbr.dentasoft.documents.internal;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Where {@code clamd} listens and how long a document waits for it ({@code dentasoft.clamav}, M05-T02, ADR 0033).
 *
 * @param host the host of {@code clamd}: in the test environment, only reachable on the internal network {@code scan}
 * @param port its TCP port
 * @param connectTimeout how long to wait for the connection
 * @param readTimeout how long to wait for its answer once the content is sent
 * @param giveUpAfter how long after the upload a document still pending becomes {@code SCAN_FAILED}
 * @param retryBatchSize the most pending documents of a clinic each run of the retry job tries
 */
@ConfigurationProperties("dentasoft.clamav")
record ClamavProperties(
        @DefaultValue("localhost") String host,
        @DefaultValue("3310") int port,
        @DefaultValue("5s") Duration connectTimeout,
        @DefaultValue("2m") Duration readTimeout,
        @DefaultValue("24h") Duration giveUpAfter,
        @DefaultValue("50") int retryBatchSize) {

    ClamavProperties {
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("dentasoft.clamav.host is required");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("dentasoft.clamav.port must be a TCP port");
        }
        if (retryBatchSize < 1) {
            throw new IllegalArgumentException("dentasoft.clamav.retry-batch-size must be positive");
        }
    }
}
