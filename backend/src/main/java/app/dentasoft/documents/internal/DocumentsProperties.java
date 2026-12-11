package app.dentasoft.documents.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * Limits of the upload of documents ({@code dentasoft.documents}, M05-T02, ADR 0033).
 *
 * @param maxSize the largest document: the body the upload route accepts. At most {@code dentasoft.s3.max-object-size}
 * @param uploadsPerMinute uploads per minute and user
 * @param downloadUrlsPerMinute download URLs per minute and user (M05-T03)
 */
@ConfigurationProperties("dentasoft.documents")
record DocumentsProperties(
        @DefaultValue("20MB") DataSize maxSize,
        @DefaultValue("20") int uploadsPerMinute,
        @DefaultValue("120") int downloadUrlsPerMinute) {

    DocumentsProperties {
        if (maxSize.toBytes() <= 0) {
            throw new IllegalArgumentException("dentasoft.documents.max-size must be positive");
        }
        if (uploadsPerMinute <= 0) {
            throw new IllegalArgumentException("dentasoft.documents.uploads-per-minute must be positive");
        }
        if (downloadUrlsPerMinute <= 0) {
            throw new IllegalArgumentException("dentasoft.documents.download-urls-per-minute must be positive");
        }
    }
}
