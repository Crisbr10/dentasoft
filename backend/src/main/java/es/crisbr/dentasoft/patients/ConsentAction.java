package es.crisbr.dentasoft.patients;

/** What a consent record says (ADR 0028). The last one of a patient, purpose and channel is the current state. */
public enum ConsentAction {
    /** The patient agrees, having been shown a version of the legal text. */
    GRANTED,
    /** The patient withdraws their consent, or refuses it without having given it. */
    REVOKED
}
