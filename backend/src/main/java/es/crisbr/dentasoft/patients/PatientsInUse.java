package es.crisbr.dentasoft.patients;

import java.util.UUID;

/**
 * Whether a patient of the active clinic is in use, for the modules that keep data of a patient (documents, M05-T02).
 * A deactivated patient is not in use: nothing new is added to them, and their data are reached only through the
 * export (ADR 0029).
 */
public interface PatientsInUse {

    /**
     * Checks that the active clinic has the patient and that they are not deactivated. Another clinic's patient is
     * not found either.
     *
     * @throws org.springframework.web.ErrorResponseException 404 if not
     */
    void require(UUID patientId);
}
