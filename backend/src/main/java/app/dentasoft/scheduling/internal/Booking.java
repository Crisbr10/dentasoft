package app.dentasoft.scheduling.internal;

import app.dentasoft.scheduling.VisitType;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A new appointment.
 *
 * @param slot who with, where and when
 * @param reason why the patient comes, in free text: clinical data
 * @param notes clinical data too
 */
public record Booking(
        UUID patientId,
        Slot slot,
        VisitType visitType,
        @Nullable String reason,
        @Nullable String notes) {

    /** Never prints the reason nor the notes. */
    @Override
    public String toString() {
        return "Booking[slot=" + slot + ", visitType=" + visitType + "]";
    }
}
