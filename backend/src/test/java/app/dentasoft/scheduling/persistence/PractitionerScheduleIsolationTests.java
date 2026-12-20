package app.dentasoft.scheduling.persistence;

import app.dentasoft.identity.PractitionerSpecialty;
import app.dentasoft.identity.persistence.PractitionerRole;
import app.dentasoft.identity.persistence.PractitionerRoleRepository;
import app.dentasoft.tenancy.TenantIsolationTest;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/** A clinic never reads nor changes another clinic's schedules (V031, M06-T03). */
class PractitionerScheduleIsolationTests extends TenantIsolationTest<PractitionerSchedule> {

    @Autowired
    private PractitionerScheduleRepository schedules;

    @Autowired
    private PractitionerRoleRepository practitioners;

    @Override
    protected JpaRepository<PractitionerSchedule, UUID> repository() {
        return schedules;
    }

    @Override
    protected String table() {
        return "practitioner_schedule";
    }

    /** Its practitioner first, in the same clinic and transaction. */
    @Override
    protected PractitionerSchedule newEntity(int n) {
        UUID practitioner = practitioners
                .save(new PractitionerRole(null, "Dra. Pruebas " + n, PractitionerSpecialty.DENTAL_HYGIENE, "#1E88E5"))
                .getId();
        return new PractitionerSchedule(
                practitioner,
                DayOfWeek.MONDAY,
                LocalTime.of(9, 0),
                LocalTime.of(14, 0),
                LocalDate.of(2030, 1, 1),
                null);
    }

    @Override
    protected void modify(PractitionerSchedule schedule) {
        schedule.change(LocalTime.of(10, 0), schedule.getEndTime(), schedule.getValidFrom(), schedule.getValidTo());
    }

    @Override
    protected List<String> tablesToClean() {
        return List.of(table(), "practitioner_role");
    }
}
