package es.crisbr.dentasoft.patients;

/** How a consent or its revocation was obtained: part of its evidence (ADR 0028). */
public enum ConsentMethod {
    /** Told to the clinic's staff, at the clinic. */
    IN_PERSON,
    /** Signed on the clinic's tablet (M12). */
    TABLET,
    /** Through a web form. */
    WEB,
    /** Signed on paper. */
    PAPER,
    /** Told on the phone. */
    PHONE
}
