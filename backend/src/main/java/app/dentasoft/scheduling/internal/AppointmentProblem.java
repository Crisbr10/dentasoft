package app.dentasoft.scheduling.internal;

import org.springframework.http.HttpStatus;

/**
 * Why the agenda refuses a request. The code is part of the API: it names the messages ({@code problemDetail.<code>})
 * and, for a 409 and {@link #IDEMPOTENCY_KEY_REUSED}, the stable type {@code urn:dentasoft:problem:<code>}.
 */
public enum AppointmentProblem {
    NOT_FOUND(HttpStatus.NOT_FOUND, "appointment-not-found"),
    /** Its mark was asked for, and it has none: someone may have moved it since. */
    NOT_SPECIAL_CASE(HttpStatus.NOT_FOUND, "appointment-not-special-case"),
    /** It ends before it starts, or lasts more than the 12 hours the database allows (V027). */
    INVALID_INTERVAL(HttpStatus.BAD_REQUEST, "appointment-interval"),
    /** The list or the counts were asked for a period that ends before it begins. */
    INVALID_PERIOD(HttpStatus.BAD_REQUEST, "appointment-period"),
    /** A change of status that takes no slot carries a special case's reason. */
    SPECIAL_CASE_NOT_APPLICABLE(HttpStatus.BAD_REQUEST, "appointment-special-case"),
    /** The request for a new appointment has no {@code Idempotency-Key}, more than one, or one that is no UUID. */
    IDEMPOTENCY_KEY_INVALID(HttpStatus.BAD_REQUEST, "appointment-idempotency-key"),
    /** An earlier request used the same key to ask for something else. */
    IDEMPOTENCY_KEY_REUSED(HttpStatus.UNPROCESSABLE_CONTENT, "appointment-idempotency-key-reused"),
    /** Someone changed it since the client read it. The same code as in the other modules. */
    VERSION_CONFLICT(HttpStatus.CONFLICT, "version-conflict"),
    /** The practitioner has another appointment then: marking this one as a special case allows it. */
    PRACTITIONER_BUSY(HttpStatus.CONFLICT, "appointment-practitioner-busy"),
    /** The room has another appointment then: nothing allows it. */
    ROOM_BUSY(HttpStatus.CONFLICT, "appointment-room-busy"),
    INVALID_TRANSITION(HttpStatus.CONFLICT, "appointment-transition"),
    /** Its status no longer lets it change its time, practitioner or room. */
    NOT_MOVABLE(HttpStatus.CONFLICT, "appointment-not-movable"),
    /** Its patient is deactivated: it is only cancelled or closed, until they are reactivated (ADR 0043). */
    PATIENT_DEACTIVATED(HttpStatus.CONFLICT, "appointment-patient-deactivated"),
    /** Nobody is missing before the time comes: it would free a future slot. */
    NOT_STARTED(HttpStatus.CONFLICT, "appointment-not-started"),
    /** A missed appointment is only recovered on its own day. */
    ANOTHER_DAY(HttpStatus.CONFLICT, "appointment-another-day");

    private final HttpStatus status;
    private final String code;

    AppointmentProblem(HttpStatus status, String code) {
        this.status = status;
        this.code = code;
    }

    HttpStatus status() {
        return status;
    }

    String code() {
        return code;
    }
}
