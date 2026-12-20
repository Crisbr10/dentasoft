package app.dentasoft.audit;

/**
 * What kind of record an entry is about, as FHIR {@code AuditEvent.entity.what}. Stored by name in {@code
 * audit_log.entity_type}, which accepts only upper-case codes: each module adds its own entities here.
 */
public enum AuditEntityType {
    CLINIC,
    CLINIC_SETTINGS,
    LOCATION,
    HOURS_OF_OPERATION,
    CLINIC_MEMBERSHIP,
    PRACTITIONER_ROLE,
    PATIENT,
    PATIENT_CONTACT,
    /** A deactivation or reactivation of a patient, with its reason (M04-T05). */
    PATIENT_STATUS_CHANGE,
    MEDICAL_HISTORY,
    ALLERGY,
    /**
     * The clinical data of a patient (their medical history and allergies), read together (M04-T02): the entry's id is
     * the patient's.
     */
    PATIENT_CLINICAL,
    /**
     * The history of changes of a patient's medical history and allergies (M04-T03): the entry's id is the patient's.
     */
    PATIENT_CLINICAL_HISTORY,
    /**
     * The allergy alert of a patient, as other modules get it ({@code patients.AllergyAlerts}, M04-T03): the entry's id
     * is the patient's.
     */
    ALLERGY_ALERT,
    /** A version of a clinic's legal text for a consent purpose (M04-T04). */
    CONSENT_TEXT,
    /** A grant or revocation of a patient's consent to be contacted (M04-T04). */
    CONSENT_RECORD,
    /** Whether a clinic offers a consent purpose (M04-T07, ADR 0031). */
    CONSENT_PURPOSE,
    /** The consents of a patient, their current state or their history (M04-T04): the entry's id is the patient's. */
    PATIENT_CONSENTS,
    /**
     * The retention period of a patient: their last care and the date from which their records could be deleted
     * (M04-T05). The entry's id is the patient's.
     */
    PATIENT_RETENTION,
    /** A patient's data exported for their right of access (M04-T05): the entry's id is the patient's. */
    PATIENT_EXPORT,
    /**
     * The data of a blocked patient exported for a legal requirement (M04-T08, ADR 0039): the entry's id is the
     * patient's. A type of its own, so that this exceptional access is never taken for a right-of-access export.
     */
    BLOCKED_PATIENT_EXPORT,
    /** A claim, proceeding or request that keeps a patient from being blocked or destroyed (M04-T08, ADR 0039). */
    PATIENT_LEGAL_HOLD,
    /** The record of a blocked or destroyed patient, without personal data (M04-T08, ADR 0039). */
    PATIENT_ERASURE,
    /** The patients whose retention period has expired, listed (M04-T08): the entry's id is the clinic's. */
    PATIENT_ERASURE_CANDIDATES,
    /** A document of a patient: its upload, scan result and deactivation (M05-T02, ADR 0033). */
    DOCUMENT,
    /** The documents of a patient, listed (M05-T02): the entry's id is the patient's. */
    PATIENT_DOCUMENTS,
    /** The clinic's documents in quarantine, listed (M05-T02): the entry's id is the clinic's. */
    DOCUMENT_QUARANTINE,
    /**
     * A signed URL to download a document was issued (M05-T03, ADR 0034): the entry's id is the document's. The download
     * itself is not recorded: the storage does not tell the backend.
     */
    DOCUMENT_DOWNLOAD_URL,
    /**
     * The clinic's logo: its upload, scan result and removal (M05-T06, ADR 0036). Replacing it records the new logo's
     * update to clean and the previous one's deletion. Its signed URLs are not recorded: it is not personal data.
     */
    CLINIC_LOGO,
    /** An appointment of a patient: its creation and changes (M06-T01, ADR 0037). */
    APPOINTMENT,
    /** A slot of a practitioner's weekly schedule: its creation, changes and removal (M06-T03, ADR 0040). */
    PRACTITIONER_SCHEDULE,
    /** A block of a practitioner, a room or the clinic: its creation, changes and removal (M06-T03, ADR 0040). */
    AVAILABILITY_BLOCK,
    /** The clinic's own audit log, consulted on screen (M01-T09): the entry's id is the clinic's. */
    AUDIT_LOG,
    /** The clinic's own audit log, exported to CSV (M01-T09): the entry's id is the clinic's. */
    AUDIT_LOG_EXPORT
}
