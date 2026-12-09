package es.crisbr.dentasoft.patients.internal;

import es.crisbr.dentasoft.patients.PatientsInUse;
import es.crisbr.dentasoft.patients.persistence.PatientRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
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
}
