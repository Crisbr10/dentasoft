package es.crisbr.dentasoft.patients;

/**
 * Where a patient's last care comes from, for their retention period (M04-T05, ADR 0029). Until there is an agenda,
 * it is the latest of their last clinical change and their admission; M06 will add {@code APPOINTMENT_ATTENDED}, the
 * last appointment they attended.
 */
public enum LastCareSource {
    /** The last change of their medical history or allergies, withdrawals included. */
    CLINICAL_RECORD,
    /** Their admission: nothing clinical was recorded after it. */
    PATIENT_CREATED
}
