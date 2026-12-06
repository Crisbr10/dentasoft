package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.tenancy.TenantIsolationTest;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/** A clinic never reads nor changes another clinic's rows of {@code medical_history_version} (V019, M04-T03). */
class MedicalHistoryVersionIsolationTests extends TenantIsolationTest<MedicalHistoryVersion> {

    @Autowired
    private MedicalHistoryVersionRepository versions;

    @Autowired
    private MedicalHistoryRepository histories;

    @Autowired
    private PatientRepository patients;

    @Autowired
    private NationalIds nationalIds;

    @Override
    protected JpaRepository<MedicalHistoryVersion, UUID> repository() {
        return versions;
    }

    @Override
    protected String table() {
        return "medical_history_version";
    }

    /** Its patient and its history first, in the same clinic and transaction: the copy is the history's first. */
    @Override
    protected MedicalHistoryVersion newEntity(int n) {
        UUID patient = patients.save(PatientTestData.patient(n, nationalIds)).getId();
        MedicalHistory history = new MedicalHistory(patient);
        history.setConditions("Antecedente inventado " + (n + 1));
        return new MedicalHistoryVersion(histories.saveAndFlush(history), ClinicalChange.CREATED);
    }

    /** A copy has nothing to change (every column is {@code updatable = false}): only the JPQL update is tried. */
    @Override
    protected void modify(MedicalHistoryVersion version) {}

    @Override
    protected List<String> tablesToClean() {
        return List.of(table(), "medical_history", "patient");
    }
}
