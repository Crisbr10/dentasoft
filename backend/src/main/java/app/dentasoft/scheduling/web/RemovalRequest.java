package app.dentasoft.scheduling.web;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * Takes a schedule slot or a block away.
 *
 * @param version the version the client read; refused with 409 if it is no longer current
 */
public record RemovalRequest(@NotNull @PositiveOrZero Long version) {}
