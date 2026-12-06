package es.crisbr.dentasoft.patients.persistence;

/** What a copy in the clinical history records. */
public enum ClinicalChange {
    CREATED,
    UPDATED,
    /** Soft-deleted ({@code deleted_at}), never deleted: only allergies are withdrawn on their own. */
    WITHDRAWN
}
