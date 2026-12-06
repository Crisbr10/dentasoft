package es.crisbr.dentasoft.tenancy.web;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * Back to the platform's minimum retention period (ADR 0029).
 *
 * @param version the version of the settings the client read; the reset is refused with 409 if it is no longer current
 */
public record ResetRetentionRequest(@NotNull @PositiveOrZero Long version) {}
