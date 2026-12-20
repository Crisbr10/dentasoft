package app.dentasoft.scheduling.internal;

import org.springframework.http.HttpStatus;

/**
 * Why schedules, blocks or the search of free slots refuse a request (M06-T03). The code is part of the API: it names
 * the messages ({@code problemDetail.<code>}) and, for a 409, the stable type {@code urn:dentasoft:problem:<code>}.
 */
public enum AvailabilityProblem {
    SCHEDULE_NOT_FOUND(HttpStatus.NOT_FOUND, "schedule-not-found"),
    BLOCK_NOT_FOUND(HttpStatus.NOT_FOUND, "block-not-found"),
    /** It does not end after it starts, or its validity ends before it begins. */
    INVALID_SCHEDULE(HttpStatus.BAD_REQUEST, "schedule-invalid"),
    /** It does not lie inside one of the clinic's opening slots of its day. */
    OUTSIDE_OPENING_HOURS(HttpStatus.BAD_REQUEST, "schedule-outside-opening-hours"),
    /** It does not end after it starts, or lasts more than the 366 days the database allows (V031). */
    INVALID_BLOCK_INTERVAL(HttpStatus.BAD_REQUEST, "block-interval"),
    /** Its practitioner or room is not what its scope needs. */
    INVALID_BLOCK_SCOPE(HttpStatus.BAD_REQUEST, "block-scope"),
    /** A list or a search asked for a period that ends before it begins, or is longer than allowed. */
    INVALID_PERIOD(HttpStatus.BAD_REQUEST, "availability-period"),
    /** A search with both a band and explicit hours, or with hours that do not end after they start. */
    INVALID_TIME_RANGE(HttpStatus.BAD_REQUEST, "slot-time-range"),
    /** A search for slots shorter than 5 minutes or longer than 12 hours. */
    INVALID_DURATION(HttpStatus.BAD_REQUEST, "slot-duration"),
    /** A page of free slots larger than the maximum, empty, or before the first one. */
    INVALID_PAGE(HttpStatus.BAD_REQUEST, "slot-page"),
    /** Someone changed it since the client read it. The same code as in the other modules. */
    VERSION_CONFLICT(HttpStatus.CONFLICT, "version-conflict"),
    /** Another slot of the practitioner overlaps it on the same day while both are valid. */
    SCHEDULE_OVERLAP(HttpStatus.CONFLICT, "schedule-overlap");

    private final HttpStatus status;
    private final String code;

    AvailabilityProblem(HttpStatus status, String code) {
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
