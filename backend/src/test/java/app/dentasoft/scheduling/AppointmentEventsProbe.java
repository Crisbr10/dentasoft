package app.dentasoft.scheduling;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Test-only: the listener of appointment events that no module has yet, as one that works with clinics' data is written
 * (see {@code ClinicTransactions}). After {@link #failing} it fails, with a message that carries a value.
 */
@Component
class AppointmentEventsProbe {

    static final String MESSAGE = "listener failed for Okapi";

    private final List<AppointmentEvent> received = new CopyOnWriteArrayList<>();

    private volatile boolean fail;

    @Async
    @TransactionalEventListener
    public void on(AppointmentEvent event) {
        if (fail) {
            throw new IllegalStateException(MESSAGE);
        }
        received.add(event);
    }

    // Methods, not fields: the bean is a proxy because of @Async, and its fields are not the target's.

    public List<AppointmentEvent> received() {
        return received;
    }

    public void failing(boolean value) {
        fail = value;
    }
}
