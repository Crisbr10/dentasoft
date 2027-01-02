package app.dentasoft.scheduling.internal;

import app.dentasoft.identity.ActivePractitioners;
import app.dentasoft.scheduling.persistence.PractitionerScheduleRepository;
import app.dentasoft.tenancy.ClinicDirectory;
import app.dentasoft.tenancy.SetupCheck;
import app.dentasoft.tenancy.SetupStep;
import app.dentasoft.tenancy.TenantContext;
import java.time.LocalDate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link SetupStep#SCHEDULES}: one active practitioner with a schedule that has not ended is enough to give appointments. */
@Service
class SchedulesSetupCheck implements SetupCheck {

    private final PractitionerScheduleRepository schedules;
    private final ActivePractitioners practitioners;
    private final ClinicDirectory clinics;

    SchedulesSetupCheck(
            PractitionerScheduleRepository schedules, ActivePractitioners practitioners, ClinicDirectory clinics) {
        this.schedules = schedules;
        this.practitioners = practitioners;
        this.clinics = clinics;
    }

    @Override
    public SetupStep step() {
        return SetupStep.SCHEDULES;
    }

    @Override
    @PreAuthorize(ADMIN)
    @Transactional(readOnly = true)
    public boolean done() {
        LocalDate today =
                LocalDate.now(clinics.timeZone(TenantContext.current()).orElseThrow());
        return practitioners.anyActiveAmong(schedules.findPractitionersWithScheduleFrom(today));
    }
}
