package es.crisbr.dentasoft.identity.web;

import es.crisbr.dentasoft.identity.ClinicRole;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.Set;

/**
 * A user's new roles in the active clinic: one or more, which replace the ones they had (M02-T13).
 *
 * @param roles every role the user will have; a role repeated counts once
 * @param version the version of the membership the client read; the change is refused with 409 if it is no longer
 *     current
 */
public record RolesChangeRequest(
        @NotEmpty Set<@NotNull ClinicRole> roles,
        @NotNull @PositiveOrZero Long version) {}
