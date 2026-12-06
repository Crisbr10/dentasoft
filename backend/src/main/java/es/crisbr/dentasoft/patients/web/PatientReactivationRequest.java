package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.PatientReactivationReason;
import jakarta.validation.constraints.NotNull;

/**
 * Puts a deactivated patient back in use, exactly as they were.
 *
 * @param reason one of a closed list, different from the deactivation's
 */
public record PatientReactivationRequest(@NotNull PatientReactivationReason reason) {}
