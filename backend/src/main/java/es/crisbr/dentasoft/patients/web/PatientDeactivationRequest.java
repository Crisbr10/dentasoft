package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.PatientDeactivationReason;
import jakarta.validation.constraints.NotNull;

/**
 * Deactivates a patient: nothing is deleted, and an administrator can reactivate them.
 *
 * @param reason one of a closed list: there is no free text, which could hold health data
 */
public record PatientDeactivationRequest(@NotNull PatientDeactivationReason reason) {}
