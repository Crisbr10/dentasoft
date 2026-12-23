package app.dentasoft.tenancy.web;

import app.dentasoft.tenancy.AgendaView;
import app.dentasoft.tenancy.internal.ClinicConfiguration;
import app.dentasoft.tenancy.internal.ClinicConfiguration.SettingsChanges;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import org.jspecify.annotations.Nullable;

/**
 * The clinic's settings. Contact email and phone are optional: empty or missing clears them.
 *
 * @param defaultAppointmentMinutes default length of a new appointment, from 5 to 480 minutes, as the column allows
 * @param contactPhone digits and spaces, with an optional leading {@code +}
 * @param retentionYears years the clinic keeps a patient's records after their last care, from the platform's minimum
 *     to 100; empty or missing keeps the stored period (back to the minimum: {@code POST
 *     /api/v1/clinic/settings/retention-reset}). A new one below a minimum the platform raised above 5 is refused with
 *     400
 * @param erasureBlockingMonths months a blocked patient stays blocked before they may be destroyed, from 1 to 1200;
 *     empty or missing keeps the stored period
 * @param slotStepMinutes step of the grid of free slots: 5, 10, 15, 20, 30 or 60 minutes; empty or missing keeps it
 * @param afternoonStartsAt when the afternoon starts, as {@code HH:mm}; seconds are dropped; empty or missing keeps it
 * @param defaultAgendaView the view the agenda opens with for whoever has not chosen one; empty or missing keeps it
 * @param version the version of the settings the client read; the change is refused with 409 if it is no longer
 *     current
 */
public record UpdateClinicSettingsRequest(
        @NotNull @Min(5) @Max(480) Integer defaultAppointmentMinutes,
        @Nullable @Email @Size(max = 254) String contactEmail,
        @Nullable @Pattern(regexp = "\\+?[0-9 ]{0,31}") String contactPhone,

        @Schema(description = ClinicConfiguration.RETENTION_YEARS_DESCRIPTION) @Nullable @Min(5) @Max(100)
        Integer retentionYears,

        @Schema(description = ClinicConfiguration.ERASURE_BLOCKING_MONTHS_DESCRIPTION) @Nullable @Min(1) @Max(1200)
        Integer erasureBlockingMonths,

        @Schema(description = ClinicConfiguration.SLOT_STEP_MINUTES_DESCRIPTION) @Nullable @SlotStep
        Integer slotStepMinutes,

        @Schema(description = ClinicConfiguration.AFTERNOON_STARTS_AT_DESCRIPTION) @Nullable
        LocalTime afternoonStartsAt,

        @Schema(description = ClinicConfiguration.DEFAULT_AGENDA_VIEW_DESCRIPTION) @Nullable
        AgendaView defaultAgendaView,

        @NotNull @PositiveOrZero Long version) {

    SettingsChanges toChanges() {
        return new SettingsChanges(
                defaultAppointmentMinutes,
                blankToNull(contactEmail),
                blankToNull(contactPhone),
                retentionYears,
                erasureBlockingMonths,
                slotStepMinutes,
                afternoonStartsAt == null ? null : afternoonStartsAt.truncatedTo(ChronoUnit.MINUTES),
                defaultAgendaView,
                version);
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
