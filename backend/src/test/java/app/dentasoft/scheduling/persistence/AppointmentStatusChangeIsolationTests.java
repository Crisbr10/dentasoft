package app.dentasoft.scheduling.persistence;

import app.dentasoft.identity.PractitionerSpecialty;
import app.dentasoft.identity.persistence.PractitionerRole;
import app.dentasoft.identity.persistence.PractitionerRoleRepository;
import app.dentasoft.patients.persistence.Patient;
import app.dentasoft.patients.persistence.PatientRepository;
import app.dentasoft.scheduling.AppointmentStatus;
import app.dentasoft.scheduling.VisitType;
import app.dentasoft.tenancy.TenantIsolationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.test.util.ReflectionTestUtils;

/** A clinic never reads nor changes the history of another clinic's appointments (V028, M06-T02). */
class AppointmentStatusChangeIsolationTests extends TenantIsolationTest<AppointmentStatusChange> {

    private static final Instant START = Instant.parse("2030-03-04T10:00:00Z");

    @Autowired
    private AppointmentStatusChangeRepository changes;

    @Autowired
    private AppointmentRepository appointments;

    @Autowired
    private PatientRepository patients;

    @Autowired
    private PractitionerRoleRepository practitioners;

    @Override
    protected JpaRepository<AppointmentStatusChange, UUID> repository() {
        return changes;
    }

    @Override
    protected String table() {
        return "appointment_status_history";
    }

    /** Its appointment first, in the same clinic and transaction. */
    @Override
    protected AppointmentStatusChange newEntity(int n) {
        UUID patient =
                patients.save(new Patient(n + 1, "Paciente", "Prueba " + n)).getId();
        UUID practitioner = practitioners
                .save(new PractitionerRole(null, "Dra. Pruebas " + n, PractitionerSpecialty.DENTAL_HYGIENE, "#1E88E5"))
                .getId();
        UUID appointment = appointments
                .save(new Appointment(
                        patient,
                        practitioner,
                        null,
                        START,
                        START.plus(Duration.ofMinutes(30)),
                        VisitType.CHECK_UP,
                        null,
                        null))
                .getId();
        return new AppointmentStatusChange(appointment, null, AppointmentStatus.SCHEDULED);
    }

    /** The entity has no setters: the test changes a field to make Hibernate try to write it. */
    @Override
    protected void modify(AppointmentStatusChange change) {
        ReflectionTestUtils.setField(change, "updatedAt", Instant.now());
    }

    @Override
    protected List<String> tablesToClean() {
        return List.of(table(), "appointment", "patient", "practitioner_role");
    }
}
