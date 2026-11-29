package es.crisbr.dentasoft.identity.web;

import static es.crisbr.dentasoft.identity.web.PractitionerRoleRequest.COLOR;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * The new calendar colour of the practitioner's own record, as {@code #RRGGBB} in upper case. Nothing else of the
 * record can be sent: any other field is ignored.
 *
 * @param version the version of the record the client read; the change is refused with 409 if it is no longer current
 */
public record OwnAgendaColorRequest(
        @NotNull @Pattern(regexp = COLOR) String agendaColor,
        @NotNull @PositiveOrZero Long version) {}
