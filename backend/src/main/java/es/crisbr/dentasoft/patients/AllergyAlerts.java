package es.crisbr.dentasoft.patients;

import java.util.UUID;

/**
 * The allergy alert of the active clinic's patients, for the modules that treat them (odontogram, treatment plans).
 * It is health data: only {@code ODONTOLOGO} and {@code HIGIENISTA} get it, and every call is recorded in {@code
 * audit_log}, as is every denied one.
 */
public interface AllergyAlerts {

    /**
     * The patient's allergy status and the allergies to warn about.
     *
     * @throws org.springframework.web.ErrorResponseException 404 if the active clinic has no patient with {@code
     *     patientId}
     */
    AllergyAlert forPatient(UUID patientId);
}
