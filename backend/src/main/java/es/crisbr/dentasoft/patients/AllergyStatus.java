package es.crisbr.dentasoft.patients;

/**
 * What is known about a patient's allergies. "No known allergies" is not "nobody asked": only a practitioner's explicit
 * confirmation gives {@link #NO_KNOWN_ALLERGIES}, and having no allergy recorded is {@link #UNKNOWN}.
 */
public enum AllergyStatus {
    /** Nobody has confirmed whether the patient has allergies: treat them as possibly allergic. */
    UNKNOWN,
    /** A practitioner checked that the patient has no known allergies, and none has been recorded since. */
    NO_KNOWN_ALLERGIES,
    /** The patient has at least one allergy in use. */
    ALLERGIES
}
