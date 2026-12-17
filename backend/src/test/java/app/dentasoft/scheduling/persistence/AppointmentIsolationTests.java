package app.dentasoft.scheduling.persistence;

import app.dentasoft.identity.PractitionerSpecialty;
import app.dentasoft.identity.persistence.PractitionerRole;
import app.dentasoft.identity.persistence.PractitionerRoleRepository;
import app.dentasoft.patients.persistence.Patient;
import app.dentasoft.patients.persistence.PatientRepository;
import app.dentasoft.scheduling.VisitType;
import app.dentasoft.tenancy.TenantIsolationTest;
import app.dentasoft.tenancy.persistence.Location;
import app.dentasoft.tenancy.persistence.LocationRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/** A clinic never reads nor changes another clinic's appointments (V027, M06-T01). */
class AppointmentIsolationTests extends TenantIsolationTest<Appointment> {

    private static final Instant START = Instant.parse("2030-03-04T10:00:00Z");

    @Autowired
    private AppointmentRepository appointments;

    @Autowired
    private PatientRepository patients;

    @Autowired
    private PractitionerRoleRepository practitioners;

    @Autowired
    private LocationRepository locations;

    @Override
    protected JpaRepository<Appointment, UUID> repository() {
        return appointments;
    }

    @Override
    protected String table() {
        return "appointment";
    }

    /** Its patient, practitioner and room first, in the same clinic and transaction. */
    @Override
    protected Appointment newEntity(int n) {
        UUID patient =
                patients.save(new Patient(n + 1, "Paciente", "Prueba " + n)).getId();
        UUID practitioner = practitioners
                .save(new PractitionerRole(null, "Dra. Pruebas " + n, PractitionerSpecialty.DENTAL_HYGIENE, "#1E88E5"))
                .getId();
        UUID room = locations.save(new Location("Gabinete " + n, null)).getId();
        return new Appointment(
                patient,
                practitioner,
                room,
                START,
                START.plus(Duration.ofMinutes(30)),
                VisitType.CHECK_UP,
                "Motivo de prueba",
                null);
    }

    @Override
    protected void modify(Appointment appointment) {
        appointment.moveTo(
                appointment.getPractitionerRoleId(),
                appointment.getLocationId(),
                appointment.getStartsAt().plus(Duration.ofHours(1)),
                appointment.getEndsAt().plus(Duration.ofHours(1)));
    }

    @Override
    protected List<String> tablesToClean() {
        return List.of(table(), "patient", "practitioner_role", "location");
    }
}
