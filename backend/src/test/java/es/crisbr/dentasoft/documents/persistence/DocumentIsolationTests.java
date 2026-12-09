package es.crisbr.dentasoft.documents.persistence;

import es.crisbr.dentasoft.documents.DocumentCategory;
import es.crisbr.dentasoft.documents.DocumentMediaType;
import es.crisbr.dentasoft.patients.persistence.Patient;
import es.crisbr.dentasoft.patients.persistence.PatientRepository;
import es.crisbr.dentasoft.tenancy.TenantIsolationTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/** A clinic never reads nor changes another clinic's documents (V025, M05-T02). */
class DocumentIsolationTests extends TenantIsolationTest<Document> {

    @Autowired
    private DocumentRepository documents;

    @Autowired
    private PatientRepository patients;

    @Override
    protected JpaRepository<Document, UUID> repository() {
        return documents;
    }

    @Override
    protected String table() {
        return "document";
    }

    /** Its patient first, in the same clinic and transaction. */
    @Override
    protected Document newEntity(int n) {
        UUID patient =
                patients.save(new Patient(n + 1, "Paciente", "Prueba " + n)).getId();
        return Document.uploaded(
                patient,
                DocumentCategory.RADIOGRAPH,
                UUID.randomUUID(),
                "documento-" + n + ".jpg",
                DocumentMediaType.JPEG,
                1024,
                "0".repeat(64),
                Instant.now());
    }

    @Override
    protected void modify(Document document) {
        document.scannedClean(Instant.now());
    }

    @Override
    protected List<String> tablesToClean() {
        return List.of(table(), "patient");
    }
}
