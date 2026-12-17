package app.dentasoft.patients;

/**
 * Where a patient's last care comes from, for their retention period (M04-T05, ADR 0029): the latest of their last
 * attended appointment, their last clinical change and their admission.
 */
public enum LastCareSource {
    /** The start of the last appointment they attended. */
    APPOINTMENT_ATTENDED,
    /** The last change of their medical history or allergies, withdrawals included. */
    CLINICAL_RECORD,
    /** Their admission: nothing clinical was recorded after it. */
    PATIENT_CREATED
}
