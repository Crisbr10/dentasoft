package app.dentasoft.tenancy;

import java.util.OptionalInt;

/**
 * How long the active clinic keeps a patient's records after their last care (M04-T05, ADR 0029), for other modules.
 *
 * <p>The platform sets a minimum ({@code dentasoft.patients.retention.minimum-years}, never below 15 years, ADR 0039); each clinic may raise it in its settings ({@code clinic_settings.retention_years}). Nothing is deleted
 * because of it: it only says from when it could be.
 *
 * <p>For any member of the clinic.
 */
public interface ClinicRetention {

    /** The platform's minimum, in years: never below 15. */
    int minimumYears();

    /**
     * The active clinic's retention period, in years: its own, or the platform's minimum when it set none. A period
     * the clinic set below a minimum the platform raised later counts as that minimum.
     */
    int effectiveYears();

    /**
     * Months a patient blocked when their retention period expired stays blocked before they may be destroyed (V030,
     * ADR 0039); empty while the clinic has not set it, and then nobody is destroyed.
     */
    OptionalInt erasureBlockingMonths();
}
