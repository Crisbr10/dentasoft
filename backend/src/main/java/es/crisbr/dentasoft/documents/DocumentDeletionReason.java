package es.crisbr.dentasoft.documents;

/**
 * Why a document is deactivated (M05-T02, ADR 0033). A closed list: free text could hold health data. None of them
 * deletes the content: it stays in the storage until the physical deletion (M04-T08).
 */
public enum DocumentDeletionReason {
    /** It was uploaded by mistake. */
    ENTERED_IN_ERROR,
    /** It belongs to another patient. */
    WRONG_PATIENT,
    /** The same document is already uploaded. */
    DUPLICATE,
    /** ClamAV found a signature in it: only for a document in quarantine. */
    INFECTED
}
