package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.tenancy.TenantIsolationTest;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/** A clinic never reads nor changes another clinic's rows of {@code medical_history} (V016, M04-T01). */
class MedicalHistoryIsolationTests extends TenantIsolationTest<MedicalHistory> {

    @Autowired
    private MedicalHistoryRepository histories;

    @Autowired
    private PatientRepository patients;

    @Autowired
    private ClinicalHistoryRecorder recorder;

    @Autowired
    private NationalIds nationalIds;

    @Override
    protected JpaRepository<MedicalHistory, UUID> repository() {
        return histories;
    }

    @Override
    protected String table() {
        return "medical_history";
    }

    /** Its patient first, in the same clinic and transaction. */
    @Override
    protected MedicalHistory newEntity(int n) {
        UUID patient = patients.save(PatientTestData.patient(n, nationalIds)).getId();
        return history(patient, n);
    }

    /** With its copy, which the database requires at commit (V019). */
    @Override
    protected MedicalHistory save(MedicalHistory history) {
        return recorder.record(history, ClinicalChange.CREATED);
    }

    @Override
    protected void modify(MedicalHistory history) {
        history.setNotes("Observación inventada cambiada");
    }

    @Override
    protected List<String> tablesToClean() {
        return List.of("medical_history_version", table(), "patient");
    }

    private static MedicalHistory history(UUID patient, int n) {
        MedicalHistory history = new MedicalHistory(patient);
        history.setConditions("Antecedente inventado " + (n + 1));
        return history;
    }
}
