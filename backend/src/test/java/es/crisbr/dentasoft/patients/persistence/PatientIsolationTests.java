package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.tenancy.TenantIsolationTest;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/** A clinic never reads nor changes another clinic's patients (V016, M04-T01). */
class PatientIsolationTests extends TenantIsolationTest<Patient> {

    @Autowired
    private PatientRepository patients;

    @Autowired
    private NationalIds nationalIds;

    @Override
    protected JpaRepository<Patient, UUID> repository() {
        return patients;
    }

    @Override
    protected String table() {
        return "patient";
    }

    @Override
    protected Patient newEntity(int n) {
        return PatientTestData.patient(n, nationalIds);
    }

    @Override
    protected void modify(Patient patient) {
        patient.setGivenName(patient.getGivenName() + " (cambiado)");
    }
}
