package app.dentasoft.tenancy.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.dentasoft.WithJwtUser;
import app.dentasoft.tenancy.ClinicAgendaSettings;
import app.dentasoft.tenancy.ClinicAgendaSettings.OpeningSlot;
import app.dentasoft.tenancy.ClinicAgendaSettings.Settings;
import app.dentasoft.tenancy.internal.ClinicConfiguration.SettingsChanges;
import app.dentasoft.tenancy.internal.ClinicOpeningHours.Slot;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authorization.AuthorizationDeniedException;

/** What the agenda reads of the active clinic (M06-T03): its zone, its opening hours and its search settings. */
class ClinicAgendaSettingsTests extends ClinicConfigurationTestBase {

    @Autowired
    private ClinicAgendaSettings agenda;

    @Autowired
    private ClinicConfiguration configuration;

    @Autowired
    private ClinicOpeningHours hours;

    @Test
    void readsTheDefaultsOfANewClinic() {
        Settings settings = asClinicA(agenda::current);

        assertThat(settings.zone()).isEqualTo(ZoneId.of("Europe/Madrid"));
        assertThat(settings.slotStepMinutes()).isEqualTo(15);
        assertThat(settings.afternoonStartsAt()).isEqualTo(LocalTime.of(14, 0));
        assertThat(settings.openingHours()).isEmpty();
    }

    @Test
    void readsTheActiveClinicsOwnSettingsAndHours() {
        long version = asClinicA(configuration::settings).version();
        asClinicA(() -> configuration.updateSettings(
                new SettingsChanges(30, null, null, null, null, 10, LocalTime.of(15, 0), null, version)));
        asClinicA(() -> hours.replaceWeek(List.of(
                new Slot(DayOfWeek.TUESDAY, LocalTime.of(16, 0), LocalTime.of(20, 0)),
                new Slot(DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(14, 0)))));

        Settings settings = asClinicA(agenda::current);

        assertThat(settings.slotStepMinutes()).isEqualTo(10);
        assertThat(settings.afternoonStartsAt()).isEqualTo(LocalTime.of(15, 0));
        assertThat(settings.openingHours())
                .containsExactly(
                        new OpeningSlot(DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(14, 0)),
                        new OpeningSlot(DayOfWeek.TUESDAY, LocalTime.of(16, 0), LocalTime.of(20, 0)));
        assertThat(asClinicB(agenda::current).openingHours()).isEmpty();
        assertThat(asClinicB(agenda::current).slotStepMinutes()).isEqualTo(15);
    }

    @Test
    @WithJwtUser(roles = "RECEPCION")
    void everyMemberReadsThem() {
        assertThat(asClinicA(agenda::current).slotStepMinutes()).isEqualTo(15);
    }

    @Test
    @WithJwtUser(roles = "PLATFORM_ADMIN")
    void nobodyElseDoes() {
        assertThatThrownBy(() -> asClinicA(agenda::current)).isInstanceOf(AuthorizationDeniedException.class);
    }
}
