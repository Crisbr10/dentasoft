package app.dentasoft.documents.internal;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * The limits of the PDF generation ({@code dentasoft.pdf}, M05-T04, ADR 0035), so a template or data too large never
 * block the server.
 *
 * @param timeout the longest one document may take, from the template to the last byte
 * @param maxHtmlSize the largest HTML a template may produce, before it is laid out
 * @param maxPages the most pages of one document
 * @param maxOutputSize the largest PDF
 * @param threads the documents rendered at once: a document past its time may keep its thread until the renderer
 *     ends, so this also bounds how many of those there can be
 * @param queueCapacity the documents that may wait for a thread; past them the generation fails as busy
 */
@ConfigurationProperties("dentasoft.pdf")
record PdfProperties(
        @DefaultValue("30s") Duration timeout,
        @DefaultValue("2MB") DataSize maxHtmlSize,
        @DefaultValue("50") int maxPages,
        @DefaultValue("10MB") DataSize maxOutputSize,
        @DefaultValue("2") int threads,
        @DefaultValue("16") int queueCapacity) {

    PdfProperties {
        if (timeout == null || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("dentasoft.pdf.timeout must be positive");
        }
        if (maxHtmlSize == null || maxHtmlSize.toBytes() <= 0 || maxHtmlSize.toBytes() > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("dentasoft.pdf.max-html-size must be positive and below 2GB");
        }
        if (maxOutputSize == null || maxOutputSize.toBytes() <= 0 || maxOutputSize.toBytes() > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("dentasoft.pdf.max-output-size must be positive and below 2GB");
        }
        if (maxPages < 1) {
            throw new IllegalArgumentException("dentasoft.pdf.max-pages must be positive");
        }
        if (threads < 1) {
            throw new IllegalArgumentException("dentasoft.pdf.threads must be positive");
        }
        if (queueCapacity < 1) {
            throw new IllegalArgumentException("dentasoft.pdf.queue-capacity must be positive");
        }
    }
}
