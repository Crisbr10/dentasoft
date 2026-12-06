package es.crisbr.dentasoft.patients;

import java.util.List;
import java.util.UUID;

/**
 * The allergy alert of a patient ({@link AllergyAlerts}): their allergy status and the allergies to warn about, severe
 * ones and those of unknown severity. Never the notes, the milder allergies nor the medical history.
 *
 * @param allergyStatus {@link AllergyStatus#UNKNOWN} is a warning too: nobody has confirmed the patient has no allergies
 * @param allergies the allergies in use to warn about, oldest first; empty when there are none
 */
public record AllergyAlert(UUID patientId, AllergyStatus allergyStatus, List<AlertedAllergy> allergies) {

    public AllergyAlert {
        allergies = List.copyOf(allergies);
    }

    /** Never prints clinical data. */
    @Override
    public String toString() {
        return "AllergyAlert[patientId=" + patientId + ", allergyStatus=" + allergyStatus + "]";
    }

    /**
     * One allergy to warn about.
     *
     * @param severity {@link AllergySeverity#SEVERE} or {@link AllergySeverity#UNKNOWN}
     */
    public record AlertedAllergy(UUID allergyId, String substance, AllergySeverity severity) {

        /** Never prints clinical data. */
        @Override
        public String toString() {
            return "AlertedAllergy[allergyId=" + allergyId + ", severity=" + severity + "]";
        }
    }
}
