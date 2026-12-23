package app.dentasoft.scheduling.internal;

import app.dentasoft.shared.BlindIndex;
import app.dentasoft.shared.EncryptionContext;
import app.dentasoft.tenancy.TenantContext;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * What a new appointment was asked to be, as an HMAC (V032, ADR 0042): it tells a repeated request from another one
 * that uses the same key, without keeping a second copy of its clinical texts.
 */
@Component
class BookingFingerprints {

    static final String COLUMN = "appointment.idempotency_fingerprint";

    private final BlindIndex index;

    BookingFingerprints(BlindIndex index) {
        this.index = index;
    }

    /** The fingerprint of {@code booking} in the active clinic: 64 hexadecimal digits. */
    String of(Booking booking) {
        return index.of(content(booking), new EncryptionContext(TenantContext.current(), COLUMN));
    }

    /** Every field, each with its length, so no text can pass for the next field. Clinical data: never log it. */
    static String content(Booking booking) {
        Slot slot = booking.slot();
        return fields(
                booking.patientId(),
                slot.practitionerRoleId(),
                slot.locationId(),
                slot.startsAt(),
                slot.endsAt(),
                booking.visitType(),
                booking.reason(),
                booking.notes(),
                slot.specialCaseReason());
    }

    private static String fields(@Nullable Object... values) {
        return Arrays.stream(values).map(BookingFingerprints::field).collect(Collectors.joining());
    }

    private static String field(@Nullable Object value) {
        if (value == null) {
            return "-;";
        }
        String text = value.toString();
        return text.length() + ":" + text + ";";
    }
}
