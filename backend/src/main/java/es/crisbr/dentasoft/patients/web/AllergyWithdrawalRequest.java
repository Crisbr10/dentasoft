package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.AllergyWithdrawalReason;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * Withdraws an allergy: it stays stored, and the withdrawal is in its history.
 *
 * @param reason one of a closed list: there is no free text
 * @param version the version of the allergy the client read; refused with 409 if it is no longer current
 */
public record AllergyWithdrawalRequest(
        @NotNull AllergyWithdrawalReason reason,
        @NotNull @PositiveOrZero Long version) {}
