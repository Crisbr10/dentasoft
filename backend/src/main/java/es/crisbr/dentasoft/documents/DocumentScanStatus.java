package es.crisbr.dentasoft.documents;

/**
 * Where a document is in its antivirus scan (M05-T02, ADR 0033). Only {@link #CLEAN} is ever served. The other final
 * states never change: nothing found or not checked is ever turned into clean.
 */
public enum DocumentScanStatus {
    /** Not scanned yet, or ClamAV did not answer: it is tried again. */
    PENDING_SCAN,
    /** ClamAV answered that nothing was found. */
    CLEAN,
    /** ClamAV found a signature. In quarantine: never served. */
    INFECTED,
    /** ClamAV could not check it (encrypted, over its limits, an error on the file), or the retries ran out. */
    SCAN_FAILED;

    /** Whether the scan has its final answer. */
    public boolean isFinal() {
        return this != PENDING_SCAN;
    }
}
