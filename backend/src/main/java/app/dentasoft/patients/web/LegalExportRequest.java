package app.dentasoft.patients.web;

import app.dentasoft.patients.LegalHoldReason;
import jakarta.validation.constraints.NotNull;

/**
 * Asks for the legal export of a blocked patient (M04-T08, ADR 0039): why the clinic needs their data, from the same
 * closed list as a legal hold. Mandatory; no free text, which could hold health data.
 *
 * @param reason the claim, proceeding or request of an authority the export is for
 */
public record LegalExportRequest(@NotNull LegalHoldReason reason) {}
