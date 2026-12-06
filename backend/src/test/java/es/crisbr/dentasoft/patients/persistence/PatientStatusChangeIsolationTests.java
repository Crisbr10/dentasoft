package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.patients.PatientDeactivationReason;
import es.crisbr.dentasoft.tenancy.TenantIsolationTest;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/** A clinic never reads nor changes another clinic's rows of {@code patient_status_change} (V021, M04-T05). */
class PatientStatusChangeIsolationTests extends TenantIsolationTest<PatientStatusChange> {

    @Autowired
    private PatientStatusChangeRepository changes;

    @Autowired
    private PatientRepository patients;

    @Autowired
    private NationalIds nationalIds;

    @Override
    protected JpaRepository<PatientStatusChange, UUID> repository() {
        return changes;
    }

    @Override
    protected String table() {
        return "patient_status_change";
    }

    /** Its patient first, in the same clinic and transaction. */
    @Override
    protected PatientStatusChange newEntity(int n) {
        UUID patient = patients.save(PatientTestData.patient(n, nationalIds)).getId();
        return PatientStatusChange.deactivation(patient, PatientDeactivationReason.DUPLICATE, 1);
    }

    /** A change has nothing to change (every column is {@code updatable = false}): only the JPQL update is tried. */
    @Override
    protected void modify(PatientStatusChange change) {}

    @Override
    protected List<String> tablesToClean() {
        return List.of(table(), "patient");
    }
}
