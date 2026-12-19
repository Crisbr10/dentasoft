package app.dentasoft.patients.web;

import app.dentasoft.patients.LegalHoldReason;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Places a legal hold on a patient (M04-T08, ADR 0039).
 *
 * @param reason one of a closed list
 * @param note what the hold is about (the claim, the proceeding, the request), mandatory; stored encrypted
 */
public record LegalHoldRequest(
        @NotNull LegalHoldReason reason,
        @NotBlank @Size(max = 2000) String note) {}
