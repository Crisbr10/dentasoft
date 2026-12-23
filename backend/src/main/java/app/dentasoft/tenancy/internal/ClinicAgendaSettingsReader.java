package app.dentasoft.tenancy.internal;

import app.dentasoft.tenancy.AgendaView;
import app.dentasoft.tenancy.ClinicAgendaSettings;
import app.dentasoft.tenancy.TenantContext;
import app.dentasoft.tenancy.persistence.ClinicRepository;
import app.dentasoft.tenancy.persistence.ClinicSettings;
import app.dentasoft.tenancy.persistence.ClinicSettingsRepository;
import app.dentasoft.tenancy.persistence.HoursOfOperationRepository;
import java.time.ZoneId;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link ClinicAgendaSettings} from the clinic, its settings and its opening hours. */
@Service
@PreAuthorize(ConfigurationRoles.MEMBER)
class ClinicAgendaSettingsReader implements ClinicAgendaSettings {

    private final ClinicRepository clinics;
    private final ClinicSettingsRepository settings;
    private final HoursOfOperationRepository hours;

    ClinicAgendaSettingsReader(
            ClinicRepository clinics, ClinicSettingsRepository settings, HoursOfOperationRepository hours) {
        this.clinics = clinics;
        this.settings = settings;
        this.hours = hours;
    }

    @Override
    @Transactional(readOnly = true)
    public Settings current() {
        ZoneId zone = clinics.findById(TenantContext.current())
                .map(clinic -> ZoneId.of(clinic.getTimezone()))
                .orElseThrow(() -> new IllegalStateException("The active clinic does not exist"));
        ClinicSettings own = own();
        List<OpeningSlot> week = hours.findAllByOrderByDayOfWeekAscOpeningTimeAsc().stream()
                .map(slot -> new OpeningSlot(slot.getDayOfWeek(), slot.getOpeningTime(), slot.getClosingTime()))
                .toList();
        return new Settings(zone, own.getSlotStepMinutes(), own.getAfternoonStartsAt(), week);
    }

    @Override
    @Transactional(readOnly = true)
    public AgendaView defaultView() {
        return own().getDefaultAgendaView();
    }

    /** Created with the clinic by the platform (M01-T05); Row Level Security shows only the active clinic's row. */
    private ClinicSettings own() {
        return settings.findAll().stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("The active clinic has no settings"));
    }
}
