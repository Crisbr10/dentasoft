package app.dentasoft.scheduling.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * The practitioner or the room already has an active appointment in that interval: 409, with the stable type {@code
 * urn:dentasoft:problem:appointment-slot-taken}. It carries nothing about the other appointment, not even the database's
 * error, whose detail has its practitioner, room and time.
 */
public class AppointmentSlotTakenException extends ErrorResponseException {

    AppointmentSlotTakenException() {
        super(HttpStatus.CONFLICT, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.appointment-slot-taken.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.appointment-slot-taken.detail";
    }
}
