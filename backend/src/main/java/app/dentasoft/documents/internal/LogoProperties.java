package app.dentasoft.documents.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * Limits of the clinic's logo ({@code dentasoft.documents.logo}, M05-T06, ADR 0036).
 *
 * @param maxSize the largest file: the body the upload route accepts
 * @param maxWidth the widest image, in pixels, as its header says
 * @param maxHeight the tallest image, in pixels, as its header says
 */
@ConfigurationProperties("dentasoft.documents.logo")
record LogoProperties(
        @DefaultValue("2MB") DataSize maxSize,
        @DefaultValue("2000") int maxWidth,
        @DefaultValue("2000") int maxHeight) {

    /** Above this the logo is not read into memory whatever the configuration says. */
    static final DataSize HARD_MAX_SIZE = DataSize.ofMegabytes(10);

    LogoProperties {
        if (maxSize.toBytes() <= 0 || maxSize.compareTo(HARD_MAX_SIZE) > 0) {
            throw new IllegalArgumentException("dentasoft.documents.logo.max-size must be positive and at most 10MB");
        }
        if (maxWidth <= 0 || maxHeight <= 0 || maxWidth > 10_000 || maxHeight > 10_000) {
            throw new IllegalArgumentException(
                    "dentasoft.documents.logo.max-width and max-height must be between 1 and 10000");
        }
    }
}
