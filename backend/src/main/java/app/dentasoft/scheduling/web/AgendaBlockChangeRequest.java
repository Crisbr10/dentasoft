package app.dentasoft.scheduling.web;

import app.dentasoft.scheduling.BlockReason;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;

/**
 * A new reason or interval of a block, as in {@link AgendaBlockRequest}: its scope, practitioner and room never change.
 *
 * @param version the version the client read; the change is refused with 409 if it is no longer current
 */
public record AgendaBlockChangeRequest(
        @NotNull BlockReason reason,
        @NotNull Instant startsAt,
        @NotNull Instant endsAt,
        @NotNull @PositiveOrZero Long version) {}
