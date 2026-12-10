package es.crisbr.dentasoft.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import es.crisbr.dentasoft.IntegrationTest;
import es.crisbr.dentasoft.documents.InMemoryDocumentStorage;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/**
 * A document whose scan gets no answer (M05-T02, ADR 0033): {@code clamd} is not running here ({@code
 * WithTestEnvironment.CLAMAV_PORT}). It is never taken for clean: it stays {@code PENDING_SCAN}, is tried again with a
 * growing wait, and after {@code give-up-after} becomes {@code SCAN_FAILED}.
 */
@IntegrationTest
@AutoConfigureMockMvc
@Import(InMemoryDocumentStorage.Configuration.class)
class DocumentScanRetryTests extends DocumentScanTestSupport {

    private static final byte[] PDF =
            "%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);

    /** Criterion of M05-T02: «Si ClamAV no responde, se queda pendiente y se reintenta, nunca se da por bueno». */
    @Test
    void withoutAnAnswerTheDocumentStaysPendingAndIsTriedAgain() throws SQLException {
        Instant before = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        UUID document = upload(PDF);

        StoredScan first =
                await().atMost(Duration.ofSeconds(30)).until(() -> scanOf(document), scan -> scan.attempts() == 1);
        assertThat(first.status()).isEqualTo("PENDING_SCAN");
        assertThat(first.scannedAt()).isNull();
        assertThat(first.nextScanAt())
                .isBetween(before.plusSeconds(55), Instant.now().plusSeconds(65));

        backdate(document, "2 minutes");
        scans.retryDue();

        StoredScan second = scanOf(document);
        assertThat(second.status()).isEqualTo("PENDING_SCAN");
        assertThat(second.attempts()).isEqualTo(2);
        assertThat(second.nextScanAt()).isAfter(Instant.now().plusSeconds(115));
    }

    /** The job only tries those whose next try is due. */
    @Test
    void aDocumentNotYetDueIsNotTried() throws SQLException {
        UUID document = upload(PDF);
        StoredScan first =
                await().atMost(Duration.ofSeconds(30)).until(() -> scanOf(document), scan -> scan.attempts() == 1);

        scans.retryDue();

        assertThat(scanOf(document)).isEqualTo(first);
    }

    @Test
    void afterADayWithoutAnAnswerTheScanFails() throws SQLException {
        UUID document = upload(PDF);
        await().atMost(Duration.ofSeconds(30)).until(() -> scanOf(document), scan -> scan.attempts() == 1);

        backdate(document, "24 hours 1 minute");
        scans.retryDue();

        StoredScan scan = scanOf(document);
        assertThat(scan.status()).isEqualTo("SCAN_FAILED");
        assertThat(scan.scannedAt()).isNotNull();
        assertThat(scan.nextScanAt()).isNull();
    }

    @ParameterizedTest
    @CsvSource({"0, 1", "1, 2", "2, 4", "3, 8", "5, 32", "6, 60", "40, 60", "2147483647, 60"})
    void theWaitDoublesUpToAnHour(int attempts, long minutes) {
        assertThat(DocumentScans.waitAfter(attempts)).isEqualTo(Duration.ofMinutes(minutes));
    }
}
