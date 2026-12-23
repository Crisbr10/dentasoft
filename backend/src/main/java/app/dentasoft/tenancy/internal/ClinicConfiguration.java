package app.dentasoft.tenancy.internal;

import app.dentasoft.tenancy.AgendaView;
import app.dentasoft.tenancy.TenantContext;
import app.dentasoft.tenancy.persistence.Clinic;
import app.dentasoft.tenancy.persistence.ClinicRepository;
import app.dentasoft.tenancy.persistence.ClinicSettings;
import app.dentasoft.tenancy.persistence.ClinicSettingsRepository;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The active clinic's own data and settings, which {@code ADMIN_CLINICA} edits and every other role of the clinic only
 * reads (M01-T06, M01-T10; see {@link ConfigurationRoles}). Always the clinic of {@link TenantContext}: no method takes
 * a clinic id.
 *
 * <p>The clinic edits its name and time zone; its legal name and tax id are shown but only the platform corrects them
 * (M01-T11).
 *
 * <p>Its settings carry its retention period of patient records (M04-T05, ADR 0029), never below the platform's
 * minimum.
 */
@Service
@PreAuthorize(ConfigurationRoles.ADMIN)
public class ClinicConfiguration {

    private final ClinicRepository clinics;
    private final ClinicSettingsRepository settings;
    private final RetentionProperties retention;

    ClinicConfiguration(ClinicRepository clinics, ClinicSettingsRepository settings, RetentionProperties retention) {
        this.clinics = clinics;
        this.settings = settings;
        this.retention = retention;
    }

    @PreAuthorize(ConfigurationRoles.MEMBER)
    @Transactional(readOnly = true)
    public ClinicDetails clinic() {
        return ClinicDetails.of(activeClinic());
    }

    /** @throws VersionConflictException if the clinic changed since the client read {@code changes.version()} */
    @Transactional
    public ClinicDetails updateClinic(ClinicChanges changes) {
        Clinic clinic = activeClinic();
        Versions.require(clinic, changes.version());
        clinic.setName(changes.name());
        clinic.setTimezone(changes.timezone());
        Versions.flush(clinics);
        return ClinicDetails.of(clinic);
    }

    @PreAuthorize(ConfigurationRoles.MEMBER)
    @Transactional(readOnly = true)
    public SettingsDetails settings() {
        return SettingsDetails.of(activeSettings(), retention);
    }

    /**
     * Saves the clinic's settings. A {@code null} {@code changes.retentionYears()} keeps the stored period: saving the
     * other settings never clears it, and going back to the platform's minimum is {@link #resetRetention}.
     *
     * @throws RetentionBelowMinimumException if {@code changes.retentionYears()} is a new period below the platform's
     *     minimum. The stored period sent back unchanged is accepted even if the platform raised its minimum above it
     *     afterwards: the minimum applies anyway, and the clinic can still save its other settings.
     * @throws VersionConflictException if the settings changed since the client read {@code changes.version()}
     */
    @Transactional
    public SettingsDetails updateSettings(SettingsChanges changes) {
        ClinicSettings current = activeSettings();
        Integer retentionYears = changes.retentionYears();
        if (retentionYears != null
                && retentionYears < retention.minimumYears()
                && !retentionYears.equals(current.getRetentionYears())) {
            throw new RetentionBelowMinimumException(retention.minimumYears());
        }
        Versions.require(current, changes.version());
        current.setDefaultAppointmentMinutes(changes.defaultAppointmentMinutes());
        current.setContactEmail(changes.contactEmail());
        current.setContactPhone(changes.contactPhone());
        if (retentionYears != null) {
            current.setRetentionYears(retentionYears);
        }
        if (changes.erasureBlockingMonths() != null) {
            current.setErasureBlockingMonths(changes.erasureBlockingMonths());
        }
        if (changes.slotStepMinutes() != null) {
            current.setSlotStepMinutes(changes.slotStepMinutes());
        }
        if (changes.afternoonStartsAt() != null) {
            current.setAfternoonStartsAt(changes.afternoonStartsAt());
        }
        if (changes.defaultAgendaView() != null) {
            current.setDefaultAgendaView(changes.defaultAgendaView());
        }
        Versions.flush(settings);
        return SettingsDetails.of(current, retention);
    }

    /**
     * The clinic stops having a retention period of its own, and the platform's minimum applies: the only way back to
     * it, as saving the settings never clears the period. Nothing changes, and nothing is recorded, if it had none.
     *
     * @throws VersionConflictException if the settings changed since the client read {@code version}
     */
    @Transactional
    public SettingsDetails resetRetention(long version) {
        ClinicSettings current = activeSettings();
        Versions.require(current, version);
        current.setRetentionYears(null);
        Versions.flush(settings);
        return SettingsDetails.of(current, retention);
    }

    /** Row Level Security shows only the active clinic's row, so a missing one is a bug, never another clinic's. */
    private Clinic activeClinic() {
        UUID id = TenantContext.current();
        return clinics.findById(id).orElseThrow(() -> new IllegalStateException("The active clinic does not exist"));
    }

    /** Created with the clinic by the platform (M01-T05), one per clinic. */
    private ClinicSettings activeSettings() {
        return settings.findAll().stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("The active clinic has no settings"));
    }

    /** The clinic as its configuration API returns it. */
    @Schema(name = "ClinicConfigurationDetails")
    public record ClinicDetails(
            UUID id, String name, String legalName, String taxId, String timezone, String locale, long version) {

        static ClinicDetails of(Clinic clinic) {
            return new ClinicDetails(
                    clinic.getId(),
                    clinic.getName(),
                    clinic.getLegalName(),
                    clinic.getTaxId(),
                    clinic.getTimezone(),
                    clinic.getLocale(),
                    clinic.getVersion());
        }
    }

    /** What the clinic changes of itself; already validated by the web layer. */
    public record ClinicChanges(String name, String timezone, long version) {}

    /**
     * The clinic's settings.
     *
     * @param retentionYears the retention period the clinic set; {@code null} for the platform's minimum
     * @param minimumRetentionYears the platform's minimum, below which the clinic cannot set it
     * @param effectiveRetentionYears the period that applies: {@code retentionYears}, or the minimum
     */
    public record SettingsDetails(
            int defaultAppointmentMinutes,
            @Nullable String contactEmail,
            @Nullable String contactPhone,

            @Schema(description = RETENTION_YEARS_DESCRIPTION) @Nullable
            Integer retentionYears,

            @Schema(description = "The platform's minimum retention period, in years: never below 15.")
            int minimumRetentionYears,

            @Schema(description = "The retention period that applies, in years: retentionYears, or the minimum.")
            int effectiveRetentionYears,

            @Schema(description = ERASURE_BLOCKING_MONTHS_DESCRIPTION) @Nullable
            Integer erasureBlockingMonths,

            @Schema(description = SLOT_STEP_MINUTES_DESCRIPTION)
            int slotStepMinutes,

            @Schema(description = AFTERNOON_STARTS_AT_DESCRIPTION)
            LocalTime afternoonStartsAt,

            @Schema(description = DEFAULT_AGENDA_VIEW_DESCRIPTION)
            AgendaView defaultAgendaView,

            long version) {

        static SettingsDetails of(ClinicSettings settings, RetentionProperties retention) {
            return new SettingsDetails(
                    settings.getDefaultAppointmentMinutes(),
                    settings.getContactEmail(),
                    settings.getContactPhone(),
                    settings.getRetentionYears(),
                    retention.minimumYears(),
                    retention.effectiveYears(settings.getRetentionYears()),
                    settings.getErasureBlockingMonths(),
                    settings.getSlotStepMinutes(),
                    settings.getAfternoonStartsAt(),
                    settings.getDefaultAgendaView(),
                    settings.getVersion());
        }
    }

    /**
     * What the API says of the clinic's retention period: the clinic must check the rules of its autonomous community,
     * as Dentasoft neither knows nor applies them (ADR 0029).
     */
    public static final String RETENTION_YEARS_DESCRIPTION = "Years the clinic keeps a patient's records after their"
            + " last care, from the platform's minimum (never below 15) to 100; null when the clinic has none and the"
            + " minimum applies. Saving the settings without it, or with null, keeps the stored period: going back to"
            + " the minimum is POST /api/v1/clinic/settings/retention-reset. Every change is audited with the period"
            + " before and after. Nothing is deleted"
            + " automatically. Before setting it, the clinic must check the rules of its autonomous community: Ley"
            + " 41/2002 sets at least 5 years from the discharge of each care process, and some communities require"
            + " more (Catalonia, for example, 15).";

    /** What the API says of the clinic's blocking period before destroying a blocked patient (ADR 0039). */
    public static final String ERASURE_BLOCKING_MONTHS_DESCRIPTION = "Months a patient blocked when their retention"
            + " period expired stays blocked before an administrator may destroy their records, from 1 to 1200; null"
            + " while the clinic has not set it, and then no patient is destroyed. Saving the settings without it, or"
            + " with null, keeps the stored period. Every change is audited with the period before and after. The"
            + " clinic sets it with its lawyer: Dentasoft proposes no value.";

    /** What the API says of the step of the grid of free slots (ADR 0040). */
    public static final String SLOT_STEP_MINUTES_DESCRIPTION = "Free slots start at multiples of this step, in minutes"
            + " from midnight of the clinic's wall clock: 5, 10, 15, 20, 30 or 60; 15 unless the clinic changes it."
            + " Saving the settings without it, or with null, keeps the stored step.";

    /** What the API says of the start of the afternoon (ADR 0040). */
    public static final String AFTERNOON_STARTS_AT_DESCRIPTION = "Wall-clock time of the clinic when the morning ends"
            + " and the afternoon starts, for the search of free slots (HH:mm); 14:00 unless the clinic changes it."
            + " Saving the settings without it, or with null, keeps the stored time.";

    /** What the API says of the clinic's default view of the agenda (M06-T05). */
    public static final String DEFAULT_AGENDA_VIEW_DESCRIPTION = "The view the agenda opens with for whoever has not"
            + " chosen one in their preferences: DAY (one day, by practitioner), DAY_ROOM (one day, by room) or WEEK"
            + " (one practitioner's week); DAY unless the clinic changes it. Saving the settings without it, or with"
            + " null, keeps the stored view.";

    /**
     * The settings the clinic changes; already validated by the web layer.
     *
     * @param retentionYears the new retention period; {@code null} keeps the stored one
     * @param erasureBlockingMonths the new blocking period; {@code null} keeps the stored one
     * @param slotStepMinutes the new step of the grid; {@code null} keeps the stored one
     * @param afternoonStartsAt the new start of the afternoon, in whole minutes; {@code null} keeps the stored one
     * @param defaultAgendaView the new default view of the agenda; {@code null} keeps the stored one
     */
    public record SettingsChanges(
            int defaultAppointmentMinutes,
            @Nullable String contactEmail,
            @Nullable String contactPhone,
            @Nullable Integer retentionYears,
            @Nullable Integer erasureBlockingMonths,
            @Nullable Integer slotStepMinutes,
            @Nullable LocalTime afternoonStartsAt,
            @Nullable AgendaView defaultAgendaView,
            long version) {}
}
