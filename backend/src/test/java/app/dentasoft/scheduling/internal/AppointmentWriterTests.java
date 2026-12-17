package app.dentasoft.scheduling.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestData;
import app.dentasoft.identity.PractitionerSpecialty;
import app.dentasoft.identity.persistence.PractitionerRole;
import app.dentasoft.identity.persistence.PractitionerRoleRepository;
import app.dentasoft.patients.PatientDataExportSection;
import app.dentasoft.patients.persistence.Patient;
import app.dentasoft.patients.persistence.PatientRepository;
import app.dentasoft.scheduling.VisitType;
import app.dentasoft.scheduling.persistence.Appointment;
import app.dentasoft.tenancy.ClinicTransactions;
import app.dentasoft.tenancy.TenancyTestDatabase;
import app.dentasoft.tenancy.persistence.Location;
import app.dentasoft.tenancy.persistence.LocationRepository;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import tools.jackson.databind.json.JsonMapper;

/** An overlap the database refuses becomes a stable 409 that says nothing about the other appointment (M06-T01). */
@IntegrationTest
class AppointmentWriterTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final Instant START = Instant.parse("2030-03-04T10:00:00Z");

    @Autowired
    private AppointmentWriter writer;

    @Autowired
    private ClinicTransactions transactions;

    @Autowired
    private PatientRepository patients;

    @Autowired
    private PractitionerRoleRepository practitioners;

    @Autowired
    private LocationRepository locations;

    @Autowired
    private List<PatientDataExportSection> exportSections;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private JsonMapper json;

    private UUID patient;
    private UUID practitioner;
    private UUID room;

    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinics();
        transactions.run(CLINIC_A, () -> {
            patient = patients.save(new Patient(1, "Paciente", "Prueba")).getId();
            practitioner = practitioners
                    .save(new PractitionerRole(null, "Dra. Pruebas", PractitionerSpecialty.DENTAL_HYGIENE, "#1E88E5"))
                    .getId();
            room = locations.save(new Location("Gabinete 1", null)).getId();
        });
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of("appointment", "patient", "practitioner_role", "location"));
    }

    @Test
    void anOverlapIsASlotTakenWithoutTheDatabasesError() {
        save(appointmentAt(START));

        assertThatExceptionOfType(AppointmentSlotTakenException.class)
                .isThrownBy(() -> save(appointmentAt(START.plus(Duration.ofMinutes(15)))))
                .withNoCause()
                .satisfies(error -> assertThat(error.getSuppressed()).isEmpty());
    }

    @Test
    void anyOtherRefusedWriteIsNotASlotTaken() {
        Appointment tooLong = new Appointment(
                patient, practitioner, room, START, START.plus(Duration.ofHours(13)), VisitType.CHECK_UP, null, null);

        assertThatExceptionOfType(DataIntegrityViolationException.class).isThrownBy(() -> save(tooLong));
    }

    /** The whole body the client gets, through the application's own error handler. */
    @Test
    void theClientGetsAStableProblemWithNothingOfTheOtherAppointment() {
        save(appointmentAt(START));
        Appointment overlapping = appointmentAt(START.plus(Duration.ofMinutes(15)));
        MockMvcTester mvc =
                MockMvcTester.create(MockMvcBuilders.standaloneSetup(new BookingController(() -> save(overlapping)))
                        .setControllerAdvice(context.getBeansWithAnnotation(RestControllerAdvice.class)
                                .values()
                                .toArray())
                        .build());

        // Strictly equal: any other property, such as something of the other appointment, fails.
        assertThat(mvc.post().uri("/test/appointments"))
                .hasStatus(HttpStatus.CONFLICT)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .isStrictlyEqualTo("""
                        {
                          "type": "urn:dentasoft:problem:appointment-slot-taken",
                          "title": "Franja ocupada",
                          "status": 409,
                          "detail": "El profesional o el gabinete ya está ocupado en esa franja. Elige otra hora, otro profesional u otro gabinete."
                        }""");
    }

    /** Whoever loses the race gets the same error, whether PostgreSQL reports the overlap or a deadlock. */
    @Test
    void ofTwoRequestsAtOnceOneIsStoredAndTheOtherIsASlotTaken() throws Exception {
        for (int round = 0; round < 10; round++) {
            Instant start = START.plus(Duration.ofDays(round));
            CyclicBarrier together = new CyclicBarrier(2);
            CompletableFuture<String> one = CompletableFuture.supplyAsync(() -> book(together, start));
            CompletableFuture<String> other =
                    CompletableFuture.supplyAsync(() -> book(together, start.plus(Duration.ofMinutes(10))));

            assertThat(List.of(one.get(30, TimeUnit.SECONDS), other.get(30, TimeUnit.SECONDS)))
                    .as("round %d", round)
                    .containsExactlyInAnyOrder("stored", "AppointmentSlotTakenException");
        }
    }

    @Test
    void thePatientsExportHasTheirAppointmentsDecrypted() {
        Appointment stored = save(appointmentAt(START));
        PatientDataExportSection section = exportSections.stream()
                .filter(candidate -> candidate.name().equals("appointments"))
                .findFirst()
                .orElseThrow();

        List<?> exported = transactions.call(CLINIC_A, () -> (List<?>) section.content(patient));

        assertThat(exported).hasSize(1);
        assertThat(exported.getFirst().toString())
                .contains(stored.getId().toString())
                .doesNotContain("Motivo", "Nota");
        assertThat(json.valueToTree(exported.getFirst()).propertyNames())
                .containsExactly(
                        "id",
                        "startsAt",
                        "endsAt",
                        "status",
                        "visitType",
                        "reason",
                        "notes",
                        "practitionerRoleId",
                        "locationId",
                        "createdAt",
                        "createdBy",
                        "updatedAt");
        assertThat(json.writeValueAsString(exported))
                .contains("\"reason\":\"Motivo de prueba\"", "\"notes\":\"Nota de prueba\"");
        assertThat(transactions.call(CLINIC_B, () -> (List<?>) section.content(patient)))
                .isEmpty();
    }

    private String book(CyclicBarrier together, Instant start) {
        try {
            transactions.run(CLINIC_A, () -> {
                Appointment appointment = appointmentAt(start);
                try {
                    together.await(10, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                writer.save(appointment);
            });
            return "stored";
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    private Appointment save(Appointment appointment) {
        return transactions.call(CLINIC_A, () -> writer.save(appointment));
    }

    private Appointment appointmentAt(Instant start) {
        return new Appointment(
                patient,
                practitioner,
                room,
                start,
                start.plus(Duration.ofMinutes(30)),
                VisitType.CHECK_UP,
                "Motivo de prueba",
                "Nota de prueba");
    }

    /** What M06-T02's controller will do: write, and let the exception reach the error handler. */
    @RestController
    static class BookingController {

        private final Runnable booking;

        BookingController(Runnable booking) {
            this.booking = booking;
        }

        @PostMapping("/test/appointments")
        void book() {
            booking.run();
        }
    }
}
