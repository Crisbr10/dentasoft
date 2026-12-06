package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.patients.AllergySeverity;
import es.crisbr.dentasoft.tenancy.TenantIsolationTest;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/** A clinic never reads nor changes another clinic's rows of {@code allergy_version} (V019, M04-T03). */
class AllergyVersionIsolationTests extends TenantIsolationTest<AllergyVersion> {

    @Autowired
    private AllergyVersionRepository versions;

    @Autowired
    private AllergyRepository allergies;

    @Autowired
    private PatientRepository patients;

    @Autowired
    private NationalIds nationalIds;

    @Override
    protected JpaRepository<AllergyVersion, UUID> repository() {
        return versions;
    }

    @Override
    protected String table() {
        return "allergy_version";
    }

    /** Its patient and its allergy first, in the same clinic and transaction: the copy is the allergy's first. */
    @Override
    protected AllergyVersion newEntity(int n) {
        UUID patient = patients.save(PatientTestData.patient(n, nationalIds)).getId();
        Allergy allergy =
                allergies.saveAndFlush(new Allergy(patient, "Sustancia inventada " + (n + 1), AllergySeverity.SEVERE));
        return new AllergyVersion(allergy, ClinicalChange.CREATED, null);
    }

    /** A copy has nothing to change (every column is {@code updatable = false}): only the JPQL update is tried. */
    @Override
    protected void modify(AllergyVersion version) {}

    @Override
    protected List<String> tablesToClean() {
        return List.of(table(), "allergy", "patient");
    }
}
