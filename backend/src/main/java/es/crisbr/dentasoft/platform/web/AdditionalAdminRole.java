package es.crisbr.dentasoft.platform.web;

import es.crisbr.dentasoft.identity.ClinicRole;

/**
 * The roles the first administrator of a clinic may have besides {@code ADMIN_CLINICA} (M02-T13): the clinical roles
 * of the dentist or hygienist who owns the clinic, who is its only administrator and cannot add them later, because no
 * one changes their own roles. A closed list, so any other role is refused as an unknown value (V018 refuses it too).
 */
enum AdditionalAdminRole {
    ODONTOLOGO(ClinicRole.ODONTOLOGO),
    HIGIENISTA(ClinicRole.HIGIENISTA);

    private final ClinicRole clinicRole;

    AdditionalAdminRole(ClinicRole clinicRole) {
        this.clinicRole = clinicRole;
    }

    ClinicRole clinicRole() {
        return clinicRole;
    }
}
