package app.dentasoft.documents;

/**
 * Where a clinic's logo is in its checks (M05-T06, ADR 0036). Only {@link #CLEAN} is ever served or put in a PDF. The
 * other final states never change.
 */
public enum ClinicLogoStatus {
    /** Not scanned yet, or ClamAV did not answer: it is tried again. The previous logo is still the active one. */
    PENDING_SCAN,
    /** Scanned, decoded and encoded again as PNG without its metadata: the clinic's active logo. */
    CLEAN,
    /** ClamAV found a signature. Never decoded nor served. */
    INFECTED,
    /** ClamAV could not check it, or the retries ran out. Never decoded nor served. */
    SCAN_FAILED,
    /** Clean for ClamAV, but it could not be decoded as an image (a CMYK JPEG, a damaged file). Never served. */
    INVALID_IMAGE;

    /** Whether the checks have their final answer. */
    public boolean isFinal() {
        return this != PENDING_SCAN;
    }
}
