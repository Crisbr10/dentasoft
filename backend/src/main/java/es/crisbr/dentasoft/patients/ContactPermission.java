package es.crisbr.dentasoft.patients;

import java.util.UUID;

/**
 * The answer of {@link ContactConsents}: whether a patient may be contacted for a purpose on a channel, and why. Only
 * {@link Reason#GRANTED} allows it.
 */
public record ContactPermission(UUID patientId, ContactPurpose purpose, ContactChannel channel, Reason reason) {

    /** Why the patient may, or may not, be contacted. */
    public enum Reason {
        /** The last record is a grant. */
        GRANTED,
        /** There is no record for this purpose and channel: a consent is never presumed. */
        NO_CONSENT,
        /** The last record is a revocation. */
        REVOKED,
        /**
         * The clinic does not offer the purpose (ADR 0031): "no" whatever the last record is. The records are kept, and
         * the last one decides again if the clinic offers the purpose again.
         */
        PURPOSE_DISABLED,
        /** The patient is soft-deleted. */
        PATIENT_INACTIVE,
        /** The active clinic has no patient with that id. */
        PATIENT_NOT_FOUND
    }

    /** {@code true} only when the last record is a grant. */
    public boolean allowed() {
        return reason == Reason.GRANTED;
    }
}
