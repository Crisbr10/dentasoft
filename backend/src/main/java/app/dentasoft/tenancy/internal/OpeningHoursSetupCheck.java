package app.dentasoft.tenancy.internal;

import app.dentasoft.tenancy.SetupCheck;
import app.dentasoft.tenancy.SetupStep;
import app.dentasoft.tenancy.persistence.HoursOfOperationRepository;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link SetupStep#OPENING_HOURS}: the clinic has an opening slot. Its name and tax data come with it. */
@Service
class OpeningHoursSetupCheck implements SetupCheck {

    private final HoursOfOperationRepository hours;

    OpeningHoursSetupCheck(HoursOfOperationRepository hours) {
        this.hours = hours;
    }

    @Override
    public SetupStep step() {
        return SetupStep.OPENING_HOURS;
    }

    @Override
    @PreAuthorize(ADMIN)
    @Transactional(readOnly = true)
    public boolean done() {
        return hours.existsBy();
    }
}
