package app.dentasoft.tenancy.persistence;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedEntity;
import app.dentasoft.audit.RecordedByDatabase;
import app.dentasoft.tenancy.AgendaView;
import app.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.LocalTime;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Settings of the active clinic, one row per clinic ({@code clinic_settings}, V002). The platform creates the row
 * with the clinic (M01-T05); the clinic edits it (M01-T06).
 *
 * <p>Never holds secrets: channel credentials (SMTP, WhatsApp) go to their own encrypted table (M07-T07).
 */
@Entity
@AuditedEntity(AuditEntityType.CLINIC_SETTINGS)
@Table(name = "clinic_settings")
public class ClinicSettings extends TenantScopedEntity {

    /** Default length of a new appointment, as in the column's DEFAULT. */
    public static final int DEFAULT_APPOINTMENT_MINUTES = 30;

    /**
     * The steps the grid of free slots may have, in minutes (V031, ADR 0040): every one divides an hour, so the grid
     * stays on the same wall-clock minutes when the UTC offset changes.
     */
    public static final Set<Integer> SLOT_STEPS = Set.of(5, 10, 15, 20, 30, 60);

    /** The step of the grid of free slots, as in the column's DEFAULT. */
    public static final int DEFAULT_SLOT_STEP_MINUTES = 15;

    /** When the afternoon starts for the search of free slots, as in the column's DEFAULT. */
    public static final LocalTime DEFAULT_AFTERNOON_STARTS_AT = LocalTime.of(14, 0);

    @Column(name = "default_appointment_minutes", nullable = false)
    private int defaultAppointmentMinutes = DEFAULT_APPOINTMENT_MINUTES;

    @Column(name = "contact_email", length = 254)
    private @Nullable String contactEmail;

    @Column(name = "contact_phone", length = 32)
    private @Nullable String contactPhone;

    /**
     * Years the clinic keeps a patient's records after their last care, from 5 to 100 (V021); {@code null} for the
     * platform's minimum (ADR 0029). The database records every change, with the period before and after (V023).
     */
    @RecordedByDatabase
    @Column(name = "retention_years")
    private @Nullable Integer retentionYears;

    /**
     * Months a blocked patient stays blocked before the clinic may destroy their records, from 1 to 1200; {@code null}
     * while the clinic has not set it, and then nobody is destroyed (V030, ADR 0039). The database records every
     * change, with the period before and after.
     */
    @RecordedByDatabase
    @Column(name = "erasure_blocking_months")
    private @Nullable Integer erasureBlockingMonths;

    /** Free slots start at multiples of it, in minutes from midnight of the clinic's wall clock (V031). */
    @Column(name = "slot_step_minutes", nullable = false)
    private int slotStepMinutes = DEFAULT_SLOT_STEP_MINUTES;

    /** The morning ends and the afternoon starts at this wall-clock time of the clinic (V031). */
    @Column(name = "afternoon_starts_at", nullable = false)
    private LocalTime afternoonStartsAt = DEFAULT_AFTERNOON_STARTS_AT;

    /** The view the agenda opens with for whoever has not chosen one, as in the column's DEFAULT (V033). */
    @Enumerated(EnumType.STRING)
    @Column(name = "default_agenda_view", nullable = false, length = 10)
    private AgendaView defaultAgendaView = AgendaView.DAY;

    protected ClinicSettings() {}

    public ClinicSettings(int defaultAppointmentMinutes) {
        this.defaultAppointmentMinutes = defaultAppointmentMinutes;
    }

    public int getDefaultAppointmentMinutes() {
        return defaultAppointmentMinutes;
    }

    public void setDefaultAppointmentMinutes(int defaultAppointmentMinutes) {
        this.defaultAppointmentMinutes = defaultAppointmentMinutes;
    }

    public @Nullable String getContactEmail() {
        return contactEmail;
    }

    public void setContactEmail(@Nullable String contactEmail) {
        this.contactEmail = contactEmail;
    }

    public @Nullable String getContactPhone() {
        return contactPhone;
    }

    public void setContactPhone(@Nullable String contactPhone) {
        this.contactPhone = contactPhone;
    }

    public @Nullable Integer getRetentionYears() {
        return retentionYears;
    }

    public void setRetentionYears(@Nullable Integer retentionYears) {
        this.retentionYears = retentionYears;
    }

    public int getSlotStepMinutes() {
        return slotStepMinutes;
    }

    public void setSlotStepMinutes(int slotStepMinutes) {
        this.slotStepMinutes = slotStepMinutes;
    }

    public LocalTime getAfternoonStartsAt() {
        return afternoonStartsAt;
    }

    public void setAfternoonStartsAt(LocalTime afternoonStartsAt) {
        this.afternoonStartsAt = afternoonStartsAt;
    }

    public @Nullable Integer getErasureBlockingMonths() {
        return erasureBlockingMonths;
    }

    public void setErasureBlockingMonths(@Nullable Integer erasureBlockingMonths) {
        this.erasureBlockingMonths = erasureBlockingMonths;
    }

    public AgendaView getDefaultAgendaView() {
        return defaultAgendaView;
    }

    public void setDefaultAgendaView(AgendaView defaultAgendaView) {
        this.defaultAgendaView = defaultAgendaView;
    }
}
