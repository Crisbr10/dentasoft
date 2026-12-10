package es.crisbr.dentasoft.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import es.crisbr.dentasoft.IntegrationTest;
import es.crisbr.dentasoft.TestClamavContainer;
import es.crisbr.dentasoft.TestEicar;
import es.crisbr.dentasoft.audit.AuditLogDatabase;
import es.crisbr.dentasoft.documents.InMemoryDocumentStorage;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The scan of an uploaded document by a real {@code clamd} (M05-T02, ADR 0033): it starts as soon as the upload
 * commits, an explicit {@code OK} makes the document {@code CLEAN}, and a signature puts it in quarantine, {@code
 * INFECTED}, with the change audited.
 */
@IntegrationTest
@AutoConfigureMockMvc
@Import(InMemoryDocumentStorage.Configuration.class)
@ExtendWith(OutputCaptureExtension.class)
class DocumentScanTests extends DocumentScanTestSupport {

    private static final byte[] PDF =
            "%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);

    @DynamicPropertySource
    static void clamd(DynamicPropertyRegistry registry) {
        registry.add("dentasoft.clamav.host", TestClamavContainer::host);
        registry.add("dentasoft.clamav.port", TestClamavContainer::port);
    }

    @Test
    void aCleanDocumentBecomesClean() throws SQLException {
        UUID document = upload(PDF);

        StoredScan scan = awaitFinal(document);

        assertThat(scan.status()).isEqualTo("CLEAN");
        assertThat(scan.attempts()).isOne();
        assertThat(scan.scannedAt()).isNotNull();
        assertThat(scan.nextScanAt()).isNull();
        assertThat(scan.signature()).isNull();
    }

    /** Criterion of M05-T02: «Un fichero con virus de prueba (EICAR) se rechaza». */
    @Test
    void anInfectedDocumentIsQuarantinedAndAudited(CapturedOutput output) throws SQLException {
        UUID document = upload(TestEicar.insidePdf());

        StoredScan scan = awaitFinal(document);

        assertThat(scan.status()).isEqualTo("INFECTED");
        assertThat(scan.signature()).containsIgnoringCase("Eicar");
        assertThat(scan.scannedAt()).isNotNull();
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() ->
                        assertThat(AuditLogDatabase.actions(CLINIC_A, document)).containsExactly("CREATE", "UPDATE"));
        assertThat(output).contains("Document " + document + " is infected with");
    }

    /** Once final, a scan is never redone: neither the job nor a late listener changes it. */
    @Test
    void aFinalScanIsLeftAsItIs() throws SQLException {
        UUID document = upload(PDF);
        StoredScan scanned = awaitFinal(document);

        scans.scan(CLINIC_A, document);
        scans.retryDue();

        assertThat(scanOf(document)).isEqualTo(scanned);
    }

    private static StoredScan awaitFinal(UUID document) {
        return await().atMost(Duration.ofSeconds(30))
                .until(() -> scanOf(document), scan -> !scan.status().equals("PENDING_SCAN"));
    }
}
