package es.crisbr.dentasoft.patients;

/**
 * How serious an allergy is. {@link #SEVERE} ones, and those of {@link #UNKNOWN} severity, are shown as an alert
 * wherever the patient is treated ({@link AllergyAlerts}): better to warn too much than too little.
 */
public enum AllergySeverity {
    MILD,
    MODERATE,
    SEVERE,
    /** Nobody stated how serious it is. */
    UNKNOWN;

    /** Whether an allergy of this severity is shown as an alert. */
    public boolean isAlerted() {
        return this == SEVERE || this == UNKNOWN;
    }
}
