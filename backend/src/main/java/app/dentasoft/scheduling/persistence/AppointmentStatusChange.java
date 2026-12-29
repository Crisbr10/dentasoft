package app.dentasoft.scheduling.persistence;

import app.dentasoft.scheduling.AppointmentStatus;
import app.dentasoft.scheduling.CancellationOrigin;
import app.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A status an appointment was given ({@code appointment_status_history}, V028): who gave it is {@code createdBy} and when
 * is {@code createdAt}. The application can only insert and read it. Not audited apart: the change of the appointment
 * already is.
 */
@Entity
@Table(name = "appointment_status_history")
public class AppointmentStatusChange extends TenantScopedEntity {

    @Column(name = "appointment_id", nullable = false, updatable = false)
    private UUID appointmentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_status", updatable = false, length = 20)
    private @Nullable AppointmentStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", nullable = false, updatable = false, length = 20)
    private AppointmentStatus toStatus;

    /** Only of a cancellation, and of none written before V034. */
    @Enumerated(EnumType.STRING)
    @Column(name = "cancellation_origin", updatable = false, length = 30)
    private @Nullable CancellationOrigin cancellationOrigin;

    protected AppointmentStatusChange() {}

    /**
     * Any change but a cancellation, which is {@link #cancellation}.
     *
     * @param fromStatus the status it had, or {@code null} if it has just been given
     */
    public AppointmentStatusChange(
            UUID appointmentId, @Nullable AppointmentStatus fromStatus, AppointmentStatus toStatus) {
        this(appointmentId, fromStatus, toStatus, null);
        if (toStatus == AppointmentStatus.CANCELLED) {
            throw new IllegalArgumentException("A cancellation says where it came from");
        }
    }

    private AppointmentStatusChange(
            UUID appointmentId,
            @Nullable AppointmentStatus fromStatus,
            AppointmentStatus toStatus,
            @Nullable CancellationOrigin cancellationOrigin) {
        this.appointmentId = Objects.requireNonNull(appointmentId, "appointmentId");
        this.fromStatus = fromStatus;
        this.toStatus = Objects.requireNonNull(toStatus, "toStatus");
        this.cancellationOrigin = cancellationOrigin;
    }

    /** The cancellation of an appointment that had {@code fromStatus}. */
    public static AppointmentStatusChange cancellation(
            UUID appointmentId, AppointmentStatus fromStatus, CancellationOrigin origin) {
        return new AppointmentStatusChange(
                appointmentId, fromStatus, AppointmentStatus.CANCELLED, Objects.requireNonNull(origin, "origin"));
    }

    public UUID getAppointmentId() {
        return appointmentId;
    }

    public @Nullable AppointmentStatus getFromStatus() {
        return fromStatus;
    }

    public AppointmentStatus getToStatus() {
        return toStatus;
    }

    public @Nullable CancellationOrigin getCancellationOrigin() {
        return cancellationOrigin;
    }
}
