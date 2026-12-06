package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.patients.AllergySeverity;
import es.crisbr.dentasoft.tenancy.TenantIsolationTest;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/** A clinic never reads nor changes another clinic's rows of {@code allergy} (V016, M04-T01). */
class AllergyIsolationTests extends TenantIsolationTest<Allergy> {

    @Autowired
    private AllergyRepository allergies;

    @Autowired
    private PatientRepository patients;

    @Autowired
    private ClinicalHistoryRecorder recorder;

    @Autowired
    private NationalIds nationalIds;

    @Override
    protected JpaRepository<Allergy, UUID> repository() {
        return allergies;
    }

    @Override
    protected String table() {
        return "allergy";
    }

    /** Its patient first, in the same clinic and transaction. */
    @Override
    protected Allergy newEntity(int n) {
        UUID patient = patients.save(PatientTestData.patient(n, nationalIds)).getId();
        return new Allergy(patient, "Sustancia inventada " + (n + 1), AllergySeverity.SEVERE);
    }

    /** With its copy, which the database requires at commit (V019). */
    @Override
    protected Allergy save(Allergy allergy) {
        return recorder.record(allergy, ClinicalChange.CREATED, null);
    }

    @Override
    protected void modify(Allergy allergy) {
        allergy.setNotes("Nota inventada cambiada");
    }

    @Override
    protected List<String> tablesToClean() {
        return List.of("allergy_version", table(), "patient");
    }
}
