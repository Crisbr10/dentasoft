package es.crisbr.dentasoft.patients;

/**
 * Why an allergy is withdrawn, as the statuses of FHIR {@code AllergyIntolerance}. A closed list: free text could hold
 * health data.
 */
public enum AllergyWithdrawalReason {
    /** It was recorded by mistake, its substance included: a corrected one is recorded as a new allergy. */
    ENTERED_IN_ERROR,
    /** The patient no longer has it. */
    RESOLVED,
    /** It was checked and the patient never had it. */
    REFUTED
}
