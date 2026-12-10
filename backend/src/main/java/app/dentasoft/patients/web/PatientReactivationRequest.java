package app.dentasoft.patients.web;

import app.dentasoft.patients.PatientReactivationReason;
import jakarta.validation.constraints.NotNull;

/**
 * Puts a deactivated patient back in use, exactly as they were.
 *
 * @param reason one of a closed list, different from the deactivation's
 */
public record PatientReactivationRequest(@NotNull PatientReactivationReason reason) {}
