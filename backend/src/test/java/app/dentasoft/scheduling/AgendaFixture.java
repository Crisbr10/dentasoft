package app.dentasoft.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.TestData;
import app.dentasoft.TestPostgresConfiguration;
import app.dentasoft.TestTokens;
import app.dentasoft.identity.ClinicRole;
import app.dentasoft.identity.IdentityTestDatabase;
import app.dentasoft.identity.PractitionerSpecialty;
import app.dentasoft.identity.persistence.PractitionerRole;
import app.dentasoft.identity.persistence.PractitionerRoleRepository;
import app.dentasoft.identity.persistence.PractitionerRoleStatus;
import app.dentasoft.patients.persistence.Patient;
import app.dentasoft.patients.persistence.PatientRepository;
import app.dentasoft.scheduling.persistence.PractitionerSchedule;
import app.dentasoft.scheduling.persistence.PractitionerScheduleRepository;
import app.dentasoft.shared.ApiSecurity;
import app.dentasoft.tenancy.ClinicTransactions;
import app.dentasoft.tenancy.TenancyTestDatabase;
import app.dentasoft.tenancy.persistence.ClinicSettings;
import app.dentasoft.tenancy.persistence.ClinicSettingsRepository;
import app.dentasoft.tenancy.persistence.HoursOfOperation;
import app.dentasoft.tenancy.persistence.HoursOfOperationRepository;
import app.dentasoft.tenancy.persistence.Location;
import app.dentasoft.tenancy.persistence.LocationRepository;
import app.dentasoft.tenancy.persistence.LocationStatus;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/**
 * Two clinics with their users, and clinic A with a patient, two practitioners and two rooms, for the tests of the
 * appointments API, and the requests to it. Every value is invented.
 */
public final class AgendaFixture {

    public static final String PATH = "/api/v1/clinic/appointments";

    private static final String PATIENTS = "/api/v1/clinic/patients/";

    public static final UUID CLINIC_A = TestData.CLINIC_A.id();
    public static final UUID CLINIC_B = TestData.CLINIC_B.id();

    public static final UUID ADMIN = user(1);
    public static final UUID RECEPTIONIST = user(2);
    public static final UUID DENTIST = user(3);
    public static final UUID HYGIENIST = user(4);
    public static final UUID BILLING = user(5);
    public static final UUID RECEPTIONIST_B = user(6);
    public static final UUID ADMIN_B = user(7);

    private static final List<UUID> USERS =
            List.of(ADMIN, RECEPTIONIST, DENTIST, HYGIENIST, BILLING, RECEPTIONIST_B, ADMIN_B);

    /** 10:00 on an invented day, in UTC. */
    public static final Instant TEN = Instant.parse("2030-03-04T10:00:00Z");

    private final MockMvcTester mvc;
    private final JsonMapper json;
    private final ClinicTransactions transactions;
    private final PatientRepository patients;
    private final PractitionerRoleRepository practitioners;
    private final LocationRepository rooms;
    private final ClinicSettingsRepository settings;
    private final HoursOfOperationRepository hours;
    private final PractitionerScheduleRepository schedules;

    public UUID patient;
    public UUID practitioner;
    public UUID otherPractitioner;
    public UUID room;
    public UUID otherRoom;
    public UUID patientB;
    public UUID practitionerB;

    public AgendaFixture(MockMvcTester mvc, WebApplicationContext context) {
        this.mvc = mvc;
        this.json = context.getBean(JsonMapper.class);
        this.transactions = context.getBean(ClinicTransactions.class);
        this.patients = context.getBean(PatientRepository.class);
        this.practitioners = context.getBean(PractitionerRoleRepository.class);
        this.rooms = context.getBean(LocationRepository.class);
        this.settings = context.getBean(ClinicSettingsRepository.class);
        this.hours = context.getBean(HoursOfOperationRepository.class);
        this.schedules = context.getBean(PractitionerScheduleRepository.class);
    }

    private static UUID user(int n) {
        return UUID.fromString("5f0c2b1e-0000-4000-8000-0000000607%02d".formatted(n));
    }

    public void seed() throws SQLException {
        TenancyTestDatabase.insertClinics();
        for (UUID user : USERS) {
            IdentityTestDatabase.insertUser(user);
        }
        IdentityTestDatabase.insertMembership(CLINIC_A, ADMIN, ClinicRole.ADMIN_CLINICA, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, RECEPTIONIST, ClinicRole.RECEPCION, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, DENTIST, ClinicRole.ODONTOLOGO, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, HYGIENIST, ClinicRole.HIGIENISTA, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, BILLING, ClinicRole.FACTURACION, true);
        IdentityTestDatabase.insertMembership(CLINIC_B, RECEPTIONIST_B, ClinicRole.RECEPCION, true);
        IdentityTestDatabase.insertMembership(CLINIC_B, ADMIN_B, ClinicRole.ADMIN_CLINICA, true);
        transactions.run(CLINIC_A, () -> {
            // As the platform creates each clinic.
            settings.save(new ClinicSettings(ClinicSettings.DEFAULT_APPOINTMENT_MINUTES));
            patient = newPatient(1);
            practitioner = newPractitioner("Dra. Pruebas");
            otherPractitioner = newPractitioner("Dr. Ensayos");
            room = rooms.save(new Location("Gabinete 1", null)).getId();
            otherRoom = rooms.save(new Location("Gabinete 2", null)).getId();
        });
        transactions.run(CLINIC_B, () -> {
            patientB = newPatient(1);
            practitionerB = newPractitioner("Dra. Vecina");
        });
    }

    public void delete() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of(
                "availability_block",
                "practitioner_schedule",
                "clinic_hours_of_operation",
                "appointment_status_history",
                "appointment",
                "patient_status_change",
                "patient_erasure",
                "patient",
                "practitioner_role",
                "location",
                "clinic_settings",
                "clinic_membership"));
        IdentityTestDatabase.deleteUsers(USERS);
    }

    public UUID addPatient(int recordNumber) {
        return transactions.call(CLINIC_A, () -> newPatient(recordNumber));
    }

    /** A new patient of clinic A with these invented names. */
    public UUID addPatient(int recordNumber, String givenName, String familyName) {
        return transactions.call(
                CLINIC_A,
                () -> patients.save(new Patient(recordNumber, givenName, familyName))
                        .getId());
    }

    /**
     * Deactivates the patient as a receptionist does, through the API (M04-T05): it warns of their appointments, and
     * confirming cancels those (M04-T10).
     */
    public void deactivatePatient(UUID id) {
        assertThat(deactivate(id, upcoming(id))).as("deactivation").hasStatus(HttpStatus.NO_CONTENT);
    }

    /** What the patient's deactivation would find in the agenda. */
    public MvcTestResult pending(UUID patientId, UUID user, UUID clinic) {
        return sendTo(HttpMethod.GET, PATIENTS + patientId + "/pending-appointments", user, clinic, null);
    }

    /** The appointments the patient's deactivation warns that it cancels, as its confirmation sends them. */
    public List<Map<String, Object>> upcoming(UUID patientId) {
        MvcTestResult pending = pending(patientId, RECEPTIONIST, CLINIC_A);
        assertThat(pending).hasStatus(HttpStatus.OK);
        return AgendaFixture.<List<Map<String, Object>>>read(pending, "$.upcoming").stream()
                .map(appointment -> Map.of("id", appointment.get("id"), "version", (Object) appointment.get("version")))
                .toList();
    }

    /** Asks for the deactivation, having been warned of {@code seen}. */
    public MvcTestResult deactivate(UUID patientId, List<Map<String, Object>> seen) {
        return sendTo(
                HttpMethod.POST,
                PATIENTS + patientId + "/deactivation",
                RECEPTIONIST,
                CLINIC_A,
                Map.of("reason", "DECEASED", "appointments", seen));
    }

    /** Puts the patient back in use, as an administrator does. */
    public MvcTestResult reactivate(UUID patientId) {
        return sendTo(
                HttpMethod.POST,
                PATIENTS + patientId + "/reactivation",
                ADMIN,
                CLINIC_A,
                Map.of("reason", "PATIENT_RETURNED"));
    }

    /** Asks to cancel what a deactivated patient still has to come, having been shown {@code seen}. */
    public MvcTestResult cancelLeft(UUID patientId, UUID user, UUID clinic, List<Map<String, Object>> seen) {
        return sendTo(
                HttpMethod.POST,
                PATIENTS + patientId + "/pending-appointments/cancellation",
                user,
                clinic,
                Map.of("appointments", seen));
    }

    /** Blocks the patient, whose retention period has to have expired: {@link #admittedLongAgo}. */
    public MvcTestResult block(UUID patientId) {
        return sendTo(
                HttpMethod.POST,
                "/api/v1/clinic/patient-erasures/blocks",
                ADMIN,
                CLINIC_A,
                Map.of("patientIds", List.of(patientId)));
    }

    /** As if the patient had been admitted more than 15 years ago and not attended since, as the owner. */
    public static void admittedLongAgo(UUID patientId) throws SQLException {
        try (Connection connection = asOwnerInClinicA();
                PreparedStatement statement =
                        connection.prepareStatement("UPDATE patient SET created_at = '2005-01-15' WHERE id = ?")) {
            statement.setObject(1, patientId);
            assertThat(statement.executeUpdate()).isOne();
        }
    }

    /** Gives the appointment a status as the owner, without history: for what the application no longer lets happen. */
    public static void forceStatus(String appointment, String status) throws SQLException {
        try (Connection connection = asOwnerInClinicA();
                PreparedStatement statement =
                        connection.prepareStatement("UPDATE appointment SET status = ? WHERE id = ?")) {
            statement.setString(1, status);
            statement.setObject(2, UUID.fromString(appointment));
            assertThat(statement.executeUpdate()).isOne();
        }
    }

    /**
     * Makes the appointment another patient's, as the owner: how a patient deactivated before M04-T10 has appointments
     * to come, which the application no longer lets happen.
     */
    public static void giveTo(String appointment, UUID patientId) throws SQLException {
        try (Connection connection = asOwnerInClinicA();
                PreparedStatement statement =
                        connection.prepareStatement("UPDATE appointment SET patient_id = ? WHERE id = ?")) {
            statement.setObject(1, patientId);
            statement.setObject(2, UUID.fromString(appointment));
            assertThat(statement.executeUpdate()).isOne();
        }
    }

    public static Connection asOwnerInClinicA() throws SQLException {
        Connection connection = TestPostgresConfiguration.connectAsOwner();
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, false)")) {
            statement.setString(1, CLINIC_A.toString());
            statement.execute();
        }
        return connection;
    }

    private UUID newPatient(int recordNumber) {
        return patients.save(new Patient(recordNumber, "Paciente", "Prueba")).getId();
    }

    private UUID newPractitioner(String name) {
        return practitioners
                .save(new PractitionerRole(null, name, PractitionerSpecialty.DENTAL_HYGIENE, "#1E88E5"))
                .getId();
    }

    /** Links the practitioner record to {@code user}, as their own (M06-T03). */
    public void linkPractitioner(UUID practitionerId, UUID user) {
        transactions.run(
                CLINIC_A,
                () -> practitioners.findById(practitionerId).orElseThrow().linkUser(user));
    }

    /** Opens clinic A from {@code opening} to {@code closing} on each of {@code days}. */
    public void open(LocalTime opening, LocalTime closing, DayOfWeek... days) {
        transactions.run(CLINIC_A, () -> {
            for (DayOfWeek day : days) {
                hours.save(new HoursOfOperation(day, opening, closing));
            }
        });
    }

    /** A new active practitioner of clinic A, without a user. */
    public UUID addPractitioner(String name) {
        return transactions.call(CLINIC_A, () -> newPractitioner(name));
    }

    /** A schedule slot of clinic A, valid from {@code from} with no end, straight into the repository. */
    public void schedule(UUID practitionerId, DayOfWeek day, LocalTime start, LocalTime end, LocalDate from) {
        transactions.run(
                CLINIC_A, () -> schedules.save(new PractitionerSchedule(practitionerId, day, start, end, from, null)));
    }

    /** Changes the step of clinic A's grid of free slots. */
    public void slotStep(int minutes) {
        transactions.run(CLINIC_A, () -> settings.findAll().getFirst().setSlotStepMinutes(minutes));
    }

    public void deactivatePractitioner(UUID id) {
        transactions.run(
                CLINIC_A, () -> practitioners.findById(id).orElseThrow().setStatus(PractitionerRoleStatus.INACTIVE));
    }

    public void deactivateRoom(UUID id) {
        transactions.run(CLINIC_A, () -> rooms.findById(id).orElseThrow().setStatus(LocationStatus.INACTIVE));
    }

    /** Moves the appointment in time as the owner: the application's rules depend on the current time. */
    public static void startAt(String appointment, Instant startsAt) throws SQLException {
        try (Connection connection = asOwnerInClinicA()) {
            try (PreparedStatement statement =
                    connection.prepareStatement("UPDATE appointment SET starts_at = ?, ends_at = ? WHERE id = ?")) {
                statement.setTimestamp(1, Timestamp.from(startsAt));
                statement.setTimestamp(2, Timestamp.from(startsAt.plus(Duration.ofMinutes(30))));
                statement.setObject(3, UUID.fromString(appointment));
                assertThat(statement.executeUpdate()).isOne();
            }
        }
    }

    // Bodies

    /** A request for a half-hour appointment at {@code startsAt} with the first practitioner, in the first room. */
    public Map<String, Object> booking(Instant startsAt) {
        Map<String, Object> body = slot(startsAt);
        body.put("patientId", patient);
        body.put("visitType", "CHECK_UP");
        return body;
    }

    /** The slot of {@link #booking}, as a move takes it, without the version. */
    public Map<String, Object> slot(Instant startsAt) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("practitionerRoleId", practitioner);
        body.put("locationId", room);
        body.put("startsAt", startsAt);
        body.put("endsAt", startsAt.plus(Duration.ofMinutes(30)));
        return body;
    }

    public static Map<String, Object> with(Map<String, Object> body, String field, @Nullable Object value) {
        body.put(field, value);
        return body;
    }

    public static Map<String, Object> special(Map<String, Object> body) {
        return with(body, "specialCase", Map.of("reason", "Motivo inventado Narval"));
    }

    // Requests

    public MvcTestResult send(HttpMethod method, String path, UUID user, UUID clinic, @Nullable Object body) {
        return sendTo(method, PATH + path, user, clinic, body);
    }

    /** As {@link #send}, to any path of the API. A new appointment carries a key of its own, as a new form does. */
    public MvcTestResult sendTo(HttpMethod method, String uri, UUID user, UUID clinic, @Nullable Object body) {
        boolean books = method == HttpMethod.POST && uri.equals(PATH);
        return exchange(
                method,
                uri,
                user,
                clinic,
                body,
                books ? List.of(UUID.randomUUID().toString()) : List.of());
    }

    private MvcTestResult exchange(
            HttpMethod method, String uri, UUID user, UUID clinic, @Nullable Object body, List<String> keys) {
        MockMvcTester.MockMvcRequestBuilder request = mvc.method(method)
                .uri(uri)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString());
        for (String key : keys) {
            request = request.header(ApiSecurity.IDEMPOTENCY_KEY_HEADER, key);
        }
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        return request.exchange();
    }

    public MvcTestResult get(String path) {
        return send(HttpMethod.GET, path, RECEPTIONIST, CLINIC_A, null);
    }

    public MvcTestResult post(String path, Object body) {
        return send(HttpMethod.POST, path, RECEPTIONIST, CLINIC_A, body);
    }

    public MvcTestResult book(Map<String, Object> body) {
        return post("", body);
    }

    /** Gives an appointment with these {@code Idempotency-Key} headers: one, none or several. */
    public MvcTestResult bookWithKeys(UUID user, UUID clinic, Map<String, Object> body, String... keys) {
        return exchange(HttpMethod.POST, PATH, user, clinic, body, List.of(keys));
    }

    public MvcTestResult bookWithKey(UUID key, Map<String, Object> body) {
        return bookWithKeys(RECEPTIONIST, CLINIC_A, body, key.toString());
    }

    public String booked(Map<String, Object> body) {
        MvcTestResult created = book(body);
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return read(created, "$.id");
    }

    public MvcTestResult move(String id, int version, Map<String, Object> slot) {
        return post("/" + id + "/move", with(slot, "version", version));
    }

    public MvcTestResult assignRoom(String id, int version, @Nullable UUID room) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("locationId", room);
        body.put("version", version);
        return send(HttpMethod.PUT, "/" + id + "/location", RECEPTIONIST, CLINIC_A, body);
    }

    public MvcTestResult changeStatus(String id, int version, String status) {
        return post("/" + id + "/status", Map.of("status", status, "version", version));
    }

    /** Takes a new appointment through {@code statuses}, each change on the version the previous one left. */
    public void through(String id, String... statuses) {
        for (int version = 0; version < statuses.length; version++) {
            assertThat(changeStatus(id, version, statuses[version])).hasStatus(HttpStatus.OK);
        }
    }

    // Answers

    public static <T> T read(MvcTestResult result, String path) {
        return JsonPath.read(text(result), path);
    }

    public static String text(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    /** A 409 with the stable type of {@code code}, and nothing but the title and the detail. */
    public static void assertConflict(MvcTestResult result, String code) {
        assertThat(result).as(text(result)).hasStatus(HttpStatus.CONFLICT);
        Map<String, Object> problem = read(result, "$");
        assertThat(problem).containsEntry("type", "urn:dentasoft:problem:" + code);
        assertThat(problem.keySet()).isSubsetOf("type", "title", "status", "detail", "instance");
    }
}
