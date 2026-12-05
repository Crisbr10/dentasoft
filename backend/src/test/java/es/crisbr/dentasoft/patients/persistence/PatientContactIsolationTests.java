package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.patients.PatientContactKind;
import es.crisbr.dentasoft.tenancy.TenantIsolationTest;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/** A clinic never reads nor changes another clinic's rows of {@code patient_contact} (V016, M04-T01). */
class PatientContactIsolationTests extends TenantIsolationTest<PatientContact> {

    @Autowired
    private PatientContactRepository contacts;

    @Autowired
    private PatientRepository patients;

    @Autowired
    private NationalIds nationalIds;

    @Override
    protected JpaRepository<PatientContact, UUID> repository() {
        return contacts;
    }

    @Override
    protected String table() {
        return "patient_contact";
    }

    /** Its patient first, in the same clinic and transaction. */
    @Override
    protected PatientContact newEntity(int n) {
        UUID patient = patients.save(PatientTestData.patient(n, nationalIds)).getId();
        return new PatientContact(patient, PatientContactKind.EMERGENCY, "Contacto Inventado " + (n + 1));
    }

    @Override
    protected void modify(PatientContact contact) {
        contact.setName(contact.getName() + " (cambiado)");
    }

    @Override
    protected List<String> tablesToClean() {
        return List.of(table(), "patient");
    }
}
