package app.dentasoft.patients;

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

    /**
     * As {@link #require}, and keeps the patient in use until the caller's transaction ends: their deactivation waits
     * for it, and this one waits for a deactivation under way. Editing their record or their clinical data neither
     * waits nor makes this wait (ADR 0043).
     *
     * @throws org.springframework.web.ErrorResponseException 404 if they are not in use
     */
    void requireHeld(UUID patientId);

    /**
     * As {@link #requireHeld}, without an exception.
     *
     * @return whether the patient is in use, and so held
     */
    boolean hold(UUID patientId);
}
