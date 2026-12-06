package es.crisbr.dentasoft.identity;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * What a user is in one clinic. A member has one or more of these roles in each clinic, stored in
 * {@code clinic_membership.roles} (V018, M02-T13), never taken from the token or from Keycloak's organizations (ADR
 * 0015): the dentist who owns a clinic is both {@code ADMIN_CLINICA} and {@code ODONTOLOGO}. The same roles, in the same
 * order, as the columns of {@code docs/plan/configuracion.md}; {@code PLATFORM_ADMIN} is not one of them, it is a realm
 * role of the token. That order is also the order of the roles in the database ({@code clinic_roles_valid}, V018).
 */
public enum ClinicRole {
    ADMIN_CLINICA,
    ODONTOLOGO,
    HIGIENISTA,
    RECEPCION,
    FACTURACION;

    /**
     * {@code roles} as an unmodifiable set that iterates in this enum's order, each role once.
     *
     * @throws IllegalArgumentException if {@code roles} is empty: every membership has at least one role
     */
    public static Set<ClinicRole> setOf(Collection<ClinicRole> roles) {
        if (roles.isEmpty()) {
            throw new IllegalArgumentException("A membership has at least one clinic role");
        }
        return Collections.unmodifiableSet(EnumSet.copyOf(roles));
    }
}
