package es.crisbr.dentasoft.patients;

/**
 * Which patients a search returns by their status (M04-T05, ADR 0029). Only {@code ADMIN_CLINICA} may ask for anything
 * but {@link #ACTIVE}: for every other role, deactivated patients do not exist.
 */
public enum PatientStatusFilter {
    /** The patients in use: the default. */
    ACTIVE,
    /** The deactivated patients only. */
    DEACTIVATED,
    /** Every patient, in use or deactivated. */
    ALL
}
