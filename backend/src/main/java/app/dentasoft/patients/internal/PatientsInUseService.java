package app.dentasoft.patients.internal;

import app.dentasoft.patients.PatientsInUse;
import app.dentasoft.patients.persistence.PatientRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** {@link PatientsInUse} over the patients of the active clinic. Authorization is the caller's. */
@Service
class PatientsInUseService implements PatientsInUse {

    private final PatientRepository patients;

    PatientsInUseService(PatientRepository patients) {
        this.patients = patients;
    }

    @Override
    @Transactional(readOnly = true)
    public void require(UUID patientId) {
        patients.findById(patientId).filter(patient -> !patient.isDeleted()).orElseThrow(PatientNotFoundException::new);
    }

    /** Not read-only: PostgreSQL locks no row in a read-only transaction. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireHeld(UUID patientId) {
        if (!hold(patientId)) {
            throw new PatientNotFoundException();
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(UUID patientId) {
        return patients.holdInUse(patientId).isPresent();
    }
}
