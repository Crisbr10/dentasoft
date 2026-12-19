package app.dentasoft.patients.persistence;

import app.dentasoft.patients.LegalHoldReason;
import app.dentasoft.tenancy.TenantIsolationTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/** A clinic never reads nor changes another clinic's rows of {@code patient_legal_hold} (V030, M04-T08). */
class PatientLegalHoldIsolationTests extends TenantIsolationTest<PatientLegalHold> {

    @Autowired
    private PatientLegalHoldRepository holds;

    @Autowired
    private PatientRepository patients;

    @Autowired
    private NationalIds nationalIds;

    @Override
    protected JpaRepository<PatientLegalHold, UUID> repository() {
        return holds;
    }

    @Override
    protected String table() {
        return "patient_legal_hold";
    }

    /** Its patient first, in the same clinic and transaction. */
    @Override
    protected PatientLegalHold newEntity(int n) {
        UUID patient = patients.save(PatientTestData.patient(n, nationalIds)).getId();
        return new PatientLegalHold(patient, LegalHoldReason.CLAIM, "Reclamación inventada " + (n + 1));
    }

    /** Releasing it: the only change the application may make (V030). */
    @Override
    protected void modify(PatientLegalHold hold) {
        hold.release(Instant.now(), UUID.randomUUID());
    }

    @Override
    protected List<String> tablesToClean() {
        return List.of(table(), "patient");
    }
}
