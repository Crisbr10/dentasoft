package app.dentasoft.scheduling.persistence;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedEntity;
import app.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.SQLRestriction;
import org.jspecify.annotations.Nullable;

/**
 * A slot of a practitioner's weekly schedule ({@code practitioner_schedule}, V031, ADR 0040): a day of the week and two
 * times of the clinic's own wall clock, valid between two dates. Never an instant: which instants it covers depends on
 * the day and its UTC offset. The database refuses two slots of the same practitioner and day that overlap while both
 * are valid. Its practitioner and day never change; it is removed, not deleted.
 */
@Entity
@SQLRestriction("deleted_at IS NULL")
@AuditedEntity(AuditEntityType.PRACTITIONER_SCHEDULE)
@Table(name = "practitioner_schedule")
public class PractitionerSchedule extends TenantScopedEntity {

    /** The exclusion constraint that refuses overlapping slots. */
    public static final String OVERLAP_CONSTRAINT = "practitioner_schedule_overlap_excl";

    @Column(name = "practitioner_role_id", nullable = false, updatable = false)
    private UUID practitionerRoleId;

    /** ISO 8601, 1 = Monday, as {@link DayOfWeek#getValue()}. */
    @Column(name = "day_of_week", nullable = false, updatable = false)
    private short dayOfWeek;

    @Column(name = "start_time", nullable = false)
    private LocalTime startTime;

    @Column(name = "end_time", nullable = false)
    private LocalTime endTime;

    @Column(name = "valid_from", nullable = false)
    private LocalDate validFrom;

    @Column(name = "valid_to")
    private @Nullable LocalDate validTo;

    @Column(name = "deleted_at")
    private @Nullable Instant deletedAt;

    @Column(name = "deleted_by")
    private @Nullable UUID deletedBy;

    protected PractitionerSchedule() {}

    public PractitionerSchedule(
            UUID practitionerRoleId,
            DayOfWeek dayOfWeek,
            LocalTime startTime,
            LocalTime endTime,
            LocalDate validFrom,
            @Nullable LocalDate validTo) {
        this.practitionerRoleId = Objects.requireNonNull(practitionerRoleId, "practitionerRoleId");
        this.dayOfWeek = (short) dayOfWeek.getValue();
        change(startTime, endTime, validFrom, validTo);
    }

    public final void change(LocalTime startTime, LocalTime endTime, LocalDate validFrom, @Nullable LocalDate validTo) {
        this.startTime = Objects.requireNonNull(startTime, "startTime");
        this.endTime = Objects.requireNonNull(endTime, "endTime");
        this.validFrom = Objects.requireNonNull(validFrom, "validFrom");
        this.validTo = validTo;
    }

    /** Takes it out of the schedule for good; the row stays, so the audit log can point to it. */
    public void remove(UUID by, Instant at) {
        this.deletedBy = Objects.requireNonNull(by, "by");
        this.deletedAt = Objects.requireNonNull(at, "at");
    }

    public UUID getPractitionerRoleId() {
        return practitionerRoleId;
    }

    public DayOfWeek getDayOfWeek() {
        return DayOfWeek.of(dayOfWeek);
    }

    public LocalTime getStartTime() {
        return startTime;
    }

    /** Not included. */
    public LocalTime getEndTime() {
        return endTime;
    }

    public LocalDate getValidFrom() {
        return validFrom;
    }

    /** Included; {@code null} with no end. */
    public @Nullable LocalDate getValidTo() {
        return validTo;
    }

    public boolean isRemoved() {
        return deletedAt != null;
    }
}
