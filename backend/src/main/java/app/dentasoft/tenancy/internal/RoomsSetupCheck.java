package app.dentasoft.tenancy.internal;

import app.dentasoft.tenancy.SetupCheck;
import app.dentasoft.tenancy.SetupStep;
import app.dentasoft.tenancy.persistence.LocationRepository;
import app.dentasoft.tenancy.persistence.LocationStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link SetupStep#ROOMS}: the clinic has an active treatment room. */
@Service
class RoomsSetupCheck implements SetupCheck {

    private final LocationRepository rooms;

    RoomsSetupCheck(LocationRepository rooms) {
        this.rooms = rooms;
    }

    @Override
    public SetupStep step() {
        return SetupStep.ROOMS;
    }

    @Override
    @PreAuthorize(ADMIN)
    @Transactional(readOnly = true)
    public boolean done() {
        return rooms.existsByStatus(LocationStatus.ACTIVE);
    }
}
