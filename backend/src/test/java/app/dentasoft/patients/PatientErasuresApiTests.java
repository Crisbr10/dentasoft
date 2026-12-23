package app.dentasoft.patients;

import static app.dentasoft.SecurityResponses.assertForbidden;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestData;
import app.dentasoft.TestPostgresConfiguration;
import app.dentasoft.TestSecurityContext;
import app.dentasoft.TestTokens;
import app.dentasoft.audit.AuditLogDatabase;
import app.dentasoft.audit.AuditLogDatabase.StoredEntry;
import app.dentasoft.documents.InMemoryDocumentStorage;
import app.dentasoft.documents.StorageKey;
import app.dentasoft.documents.internal.InMemoryPatientStorage;
import app.dentasoft.identity.ClinicRole;
import app.dentasoft.identity.IdentityTestDatabase;
import app.dentasoft.patients.internal.PatientErasures;
import app.dentasoft.shared.ApiSecurity;
import app.dentasoft.tenancy.TenancyTestDatabase;
import app.dentasoft.tenancy.TenantContext;
import app.dentasoft.tenancy.persistence.ClinicSettings;
import app.dentasoft.tenancy.persistence.ClinicSettingsRepository;
import com.jayway.jsonpath.JsonPath;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Blocking patients whose retention period has expired and their legal holds, through {@code
 * /api/v1/clinic/patient-erasures} and {@code /api/v1/clinic/patients/{id}/legal-holds}, with real tokens (M04-T08, ADR
 * 0039).
 *
 * <ul>
 *   <li>A patient is a candidate once their retention period has expired, in use or deactivated, without an active
 *       legal hold and without an appointment to come.
 *   <li>Blocking is all or nothing, only on an administrator's confirmation, and the blocked patient disappears for the
 *       clinic: record, search, retention, appointments.
 *   <li>Destroying also deletes the patient's objects in the storage and leaves a record of the destruction there; if
 *       the storage fails, nothing is destroyed.
 *   <li>Only {@code ADMIN_CLINICA}; nothing crosses clinics.
 * </ul>
 *
 * <p>Every value is invented. Dates in the past are written straight to the database as its owner.
 */
@IntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@Import(InMemoryPatientStorage.Configuration.class)
class PatientErasuresApiTests {

    private static final String PATIENTS = "/api/v1/clinic/patients";
    private static final String ERASURES = "/api/v1/clinic/patient-erasures";

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000e8a1");
    private static final UUID RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000e8a2");
    private static final UUID DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000e8a3");
    private static final UUID HYGIENIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000e8a4");
    private static final UUID BILLING = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000e8a5");
    private static final UUID ADMIN_B = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000e8b1");
    private static final List<UUID> USERS = List.of(ADMIN, RECEPTIONIST, DENTIST, HYGIENIST, BILLING, ADMIN_B);
    private static final Map<String, UUID> NOT_ADMINS =
            Map.of("ODONTOLOGO", DENTIST, "HIGIENISTA", HYGIENIST, "RECEPCION", RECEPTIONIST, "FACTURACION", BILLING);

    private static final UUID PRACTITIONER = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000e8c1");
    private static final UUID ROOM = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000e8c2");

    /** Admitted long ago: with the platform's 15 years, due since 2020. */
    private static final Instant LONG_AGO = Instant.parse("2005-01-15T10:00:00Z");

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private ClinicSettingsRepository settings;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private InMemoryDocumentStorage documents;

    @Autowired
    private InMemoryPatientStorage patientStorage;

    @Autowired
    private PatientErasures erasureService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void seed() throws SQLException {
        TenancyTestDatabase.insertClinic(TestData.CLINIC_A, "ACTIVE");
        TenancyTestDatabase.insertClinic(TestData.CLINIC_B, "ACTIVE");
        for (UUID user : USERS) {
            IdentityTestDatabase.insertUser(user);
        }
        IdentityTestDatabase.insertMembership(CLINIC_A, ADMIN, ClinicRole.ADMIN_CLINICA, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, RECEPTIONIST, ClinicRole.RECEPCION, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, DENTIST, ClinicRole.ODONTOLOGO, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, HYGIENIST, ClinicRole.HIGIENISTA, true);
        IdentityTestDatabase.insertMembership(CLINIC_A, BILLING, ClinicRole.FACTURACION, true);
        IdentityTestDatabase.insertMembership(CLINIC_B, ADMIN_B, ClinicRole.ADMIN_CLINICA, true);
        for (UUID clinic : List.of(CLINIC_A, CLINIC_B)) {
            TenantContext.runAs(
                    clinic,
                    () -> transaction.executeWithoutResult(
                            status -> settings.save(new ClinicSettings(ClinicSettings.DEFAULT_APPOINTMENT_MINUTES))));
        }
        owner(
                CLINIC_A,
                "INSERT INTO practitioner_role (id, tenant_id, display_name, specialty, agenda_color, created_at,"
                        + " updated_at) VALUES (?, ?, 'Dra. Pruebas', 'DENTAL_HYGIENE', '#1E88E5', now(), now())",
                PRACTITIONER,
                CLINIC_A);
        owner(
                CLINIC_A,
                "INSERT INTO location (id, tenant_id, name, created_at, updated_at)"
                        + " VALUES (?, ?, 'Gabinete 1', now(), now())",
                ROOM,
                CLINIC_A);
    }

    @AfterEach
    void deleteData() throws SQLException {
        documents.clear();
        patientStorage.clear();
        TenancyTestDatabase.deleteClinicsAnd(List.of(
                "appointment_status_history",
                "appointment",
                "practitioner_role",
                "location",
                "allergy_version",
                "allergy",
                "patient_legal_hold",
                "patient_erasure",
                "patient_status_change",
                "patient",
                "patient_record_counter",
                "clinic_settings",
                "clinic_membership"));
        IdentityTestDatabase.deleteUsers(USERS);
    }

    // Candidates

    @Test
    void candidatesAreThePatientsDueInUseOrNotWithoutHoldsOrAppointmentsToCome() throws SQLException {
        String active = oldPatient("Ana");
        String deactivated = oldPatient("Bea");
        deactivate(deactivated);
        newPatient("Carla");
        String held = oldPatient("Dora");
        placeHold(held);
        String booked = oldPatient("Eva");
        appointment(booked, Instant.now().plus(3, ChronoUnit.DAYS), "SCHEDULED");

        MvcTestResult result = get(ERASURES + "/candidates", ADMIN, CLINIC_A);

        assertThat(result).hasStatusOk();
        assertThat(JsonPath.<List<String>>read(body(result), "$[*].patientId")).containsExactly(active, deactivated);
        assertThat(JsonPath.<List<Boolean>>read(body(result), "$[*].active")).containsExactly(true, false);
        assertThat(JsonPath.<List<String>>read(body(result), "$[*].eligibleFrom"))
                .containsExactly("2020-01-15", "2020-01-15");
        assertThat(JsonPath.<List<Integer>>read(body(result), "$[*].retentionYears"))
                .containsExactly(15, 15);
    }

    /** An attended appointment puts the last care later: a patient seen ten years ago is not due yet. */
    @Test
    void aRecentAttendedAppointmentKeepsThePatientOffTheList() throws SQLException {
        String patient = oldPatient("Ana");
        appointment(patient, Instant.now().minus(3650, ChronoUnit.DAYS), "FULFILLED");

        assertThat(JsonPath.<List<String>>read(body(get(ERASURES + "/candidates", ADMIN, CLINIC_A)), "$[*].patientId"))
                .isEmpty();
        assertThat(block(ADMIN, CLINIC_A, patient)).hasStatus(HttpStatus.CONFLICT);
    }

    // Blocking

    @Test
    void aBlockedPatientDisappearsForTheClinic() throws SQLException {
        String patient = oldPatient("Ana");
        String past = appointment(patient, Instant.parse("2010-03-01T10:00:00Z"), "FULFILLED");

        MvcTestResult blocked = block(ADMIN, CLINIC_A, patient);

        assertThat(blocked).hasStatusOk();
        assertThat(JsonPath.<String>read(body(blocked), "$[0].patientId")).isEqualTo(patient);
        assertThat(JsonPath.<String>read(body(blocked), "$[0].legalBasis")).isEqualTo("RETENTION_EXPIRED");
        assertThat(JsonPath.<String>read(body(blocked), "$[0].lastCareDate")).isEqualTo("2010-03-01");
        assertThat(JsonPath.<String>read(body(blocked), "$[0].eligibleFrom")).isEqualTo("2025-03-01");
        assertThat(JsonPath.<String>read(body(blocked), "$[0].blockedBy")).isEqualTo(ADMIN.toString());

        assertThat(get(PATIENTS + "/" + patient, ADMIN, CLINIC_A)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(get(PATIENTS + "/" + patient + "/retention", ADMIN, CLINIC_A))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(JsonPath.<List<String>>read(
                        body(send(mvc.post().uri(PATIENTS + "/search"), ADMIN, CLINIC_A, "{\"status\":\"ALL\"}")),
                        "$.content[*].id"))
                .doesNotContain(patient);
        assertThat(JsonPath.<List<String>>read(
                        body(get("/api/v1/clinic/appointments?patientId=" + patient, ADMIN, CLINIC_A)),
                        "$.content[*].id"))
                .isEmpty();
        assertThat(get("/api/v1/clinic/appointments/" + past, ADMIN, CLINIC_A)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(send(mvc.post().uri(PATIENTS + "/" + patient + "/reactivation"), ADMIN, CLINIC_A, """
                        {"reason":"PATIENT_RETURNED"}"""))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(JsonPath.<List<String>>read(body(get(ERASURES + "/candidates", ADMIN, CLINIC_A)), "$[*].patientId"))
                .isEmpty();

        // Deactivated with its own reason, and recorded without personal data.
        assertThat(owner(
                        CLINIC_A,
                        "SELECT action || ' ' || reason FROM patient_status_change WHERE patient_id = ?",
                        id(patient)))
                .containsExactly("DEACTIVATED RETENTION_EXPIRED");
        String erasure = JsonPath.read(body(blocked), "$[0].id");
        assertThat(AuditLogDatabase.entries(CLINIC_A, UUID.fromString(erasure)))
                .extracting(StoredEntry::actorId, StoredEntry::action, StoredEntry::entityType, StoredEntry::details)
                .containsExactly(tuple(ADMIN, "CREATE", "PATIENT_ERASURE", null));
    }

    /**
     * The appointment of a blocked patient is not seen, but its idempotency key is still taken (ADR 0042): the unique
     * index refuses it for anyone else, which is a 422 and never a 500.
     */
    @Test
    void theKeyOfABlockedPatientsAppointmentIsStillTaken() throws SQLException {
        String patient = oldPatient("Ana");
        String other = newPatient("Bea");
        UUID key = UUID.randomUUID();
        String past = appointment(patient, LONG_AGO, "FULFILLED");
        owner(
                CLINIC_A,
                "UPDATE appointment SET idempotency_key = ?, idempotency_fingerprint = ? WHERE id = ?",
                key,
                "0a".repeat(32),
                id(past));
        assertThat(block(ADMIN, CLINIC_A, patient)).hasStatusOk();

        assertThat(book(patient, key)).hasStatus(HttpStatus.NOT_FOUND);
        MvcTestResult refused = book(other, key);

        assertThat(refused).as(body(refused)).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(body(refused))
                .contains("urn:dentasoft:problem:appointment-idempotency-key-reused")
                .doesNotContain(patient, past);
    }

    private MvcTestResult book(String patient, UUID key) {
        return send(
                mvc.post()
                        .uri("/api/v1/clinic/appointments")
                        .header(ApiSecurity.IDEMPOTENCY_KEY_HEADER, key.toString()),
                ADMIN,
                CLINIC_A,
                """
                {"patientId":"%s","practitionerRoleId":"%s","startsAt":"2030-03-04T10:00:00Z",
                 "endsAt":"2030-03-04T10:30:00Z","visitType":"CHECK_UP"}""".formatted(patient, PRACTITIONER));
    }

    @Test
    void blockingADeactivatedPatientKeepsTheirDeactivation() throws SQLException {
        String patient = oldPatient("Bea");
        deactivate(patient);

        assertThat(block(ADMIN, CLINIC_A, patient)).hasStatusOk();

        assertThat(owner(
                        CLINIC_A,
                        "SELECT action || ' ' || reason FROM patient_status_change WHERE patient_id = ?",
                        id(patient)))
                .containsExactly("DEACTIVATED PATIENT_REQUEST");
    }

    @Test
    void blockingIsAllOrNothing() throws SQLException {
        String due = oldPatient("Ana");
        String recent = newPatient("Carla");

        MvcTestResult refused = block(ADMIN, CLINIC_A, due, recent);

        assertThat(refused).hasStatus(HttpStatus.CONFLICT);
        assertThat(refused).bodyJson().extractingPath("$.title").isEqualTo("Paciente no elegible");
        assertThat(get(PATIENTS + "/" + due, ADMIN, CLINIC_A)).hasStatusOk();
        assertThat(owner(CLINIC_A, "SELECT id::text FROM patient_erasure")).isEmpty();
    }

    @Test
    void aHeldPatientOrOneWithAnAppointmentToComeIsNotBlocked() throws SQLException {
        String held = oldPatient("Dora");
        placeHold(held);
        String booked = oldPatient("Eva");
        appointment(booked, Instant.now().plus(1, ChronoUnit.HOURS), "CONFIRMED");

        assertThat(block(ADMIN, CLINIC_A, held)).hasStatus(HttpStatus.CONFLICT);
        assertThat(block(ADMIN, CLINIC_A, booked)).hasStatus(HttpStatus.CONFLICT);
    }

    @Test
    void anotherClinicNeitherListsNorBlocksThePatient() throws SQLException {
        String patient = oldPatient("Ana");

        assertThat(JsonPath.<List<String>>read(
                        body(get(ERASURES + "/candidates", ADMIN_B, CLINIC_B)), "$[*].patientId"))
                .isEmpty();
        assertThat(block(ADMIN_B, CLINIC_B, patient)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(get(PATIENTS + "/" + patient, ADMIN, CLINIC_A)).hasStatusOk();
    }

    @Test
    void onlyTheClinicsAdministratorListsBlocksAndDestroys() throws SQLException {
        String patient = oldPatient("Ana");

        NOT_ADMINS.forEach((role, user) -> {
            assertForbidden(get(ERASURES + "/candidates", user, CLINIC_A));
            assertForbidden(block(user, CLINIC_A, patient));
            assertForbidden(get(PATIENTS + "/" + patient + "/legal-holds", user, CLINIC_A));
            assertForbidden(send(mvc.post().uri(PATIENTS + "/" + patient + "/legal-holds"), user, CLINIC_A, HOLD));
            assertForbidden(get(ERASURES + "/blocked", user, CLINIC_A));
            assertForbidden(destroy(user, CLINIC_A, patient));
            assertForbidden(send(
                    mvc.post().uri(PATIENTS + "/" + patient + "/legal-holds/" + UUID.randomUUID() + "/release"),
                    user,
                    CLINIC_A,
                    "{}"));
        });
        assertThat(get(PATIENTS + "/" + patient, ADMIN, CLINIC_A)).hasStatusOk();
    }

    @Test
    void aBlockNeedsAtLeastOnePatient() {
        assertThat(send(mvc.post().uri(ERASURES + "/blocks"), ADMIN, CLINIC_A, "{\"patientIds\":[]}"))
                .hasStatus(HttpStatus.BAD_REQUEST);
    }

    // Destruction

    /** Once the blocking period has ended, the administrator destroys the patient: only the record stays. */
    @Test
    void aBlockedPatientIsDestroyedOnceTheBlockingPeriodEnded() throws SQLException {
        String patient = oldPatient("Ana");
        addAllergy(patient);
        String erasure = JsonPath.read(body(block(ADMIN, CLINIC_A, patient)), "$[0].id");
        setBlockingMonths(1);
        blockedMonthsAgo(patient, 2);

        MvcTestResult listed = get(ERASURES + "/blocked", ADMIN, CLINIC_A);
        assertThat(JsonPath.<List<String>>read(body(listed), "$[*].erasure.patientId"))
                .containsExactly(patient);
        assertThat(JsonPath.<List<Boolean>>read(body(listed), "$[*].destroyable"))
                .containsExactly(true);

        List<StorageKey> objects = List.of(storeDocument(CLINIC_A, patient), storeDocument(CLINIC_A, patient));
        StorageKey others = storeDocument(CLINIC_A, UUID.randomUUID().toString());

        MvcTestResult destroyed = destroy(ADMIN, CLINIC_A, patient);

        assertThat(destroyed).hasStatusOk();
        assertThat(JsonPath.<String>read(body(destroyed), "$[0].id")).isEqualTo(erasure);
        // The objects of the patient are gone, only theirs; and the record of the destruction is in the storage.
        assertThat(documents.objects().keySet()).containsExactly(others).doesNotContainAnyElementsOf(objects);
        assertThat(patientStorage.erased()).containsExactly(id(patient));
        assertThat(patientStorage.recordKeys()).containsExactly(CLINIC_A + "/erasures/" + erasure + ".json");
        assertThat(JsonPath.<Map<String, Object>>read(patientStorage.record(CLINIC_A, id(erasure)), "$"))
                .containsOnlyKeys(
                        "erasureId",
                        "clinicId",
                        "patientId",
                        "legalBasis",
                        "lastCareDate",
                        "retentionYears",
                        "eligibleFrom",
                        "blockedAt",
                        "blockedBy",
                        "blockingMonths",
                        "destroyedAt",
                        "destroyedBy")
                .containsEntry("erasureId", erasure)
                .containsEntry("clinicId", CLINIC_A.toString())
                .containsEntry("patientId", patient)
                .containsEntry("legalBasis", "RETENTION_EXPIRED")
                .containsEntry("retentionYears", 15)
                .containsEntry("eligibleFrom", "2020-01-15")
                .containsEntry("blockedBy", ADMIN.toString())
                .containsEntry("blockingMonths", 1)
                .containsEntry("destroyedBy", ADMIN.toString());
        String record = patientStorage.record(CLINIC_A, id(erasure));
        assertThat(Instant.parse(JsonPath.read(record, "$.destroyedAt")))
                .isEqualTo(Instant.parse(JsonPath.read(body(destroyed), "$[0].destroyedAt")));
        assertThat(Instant.parse(JsonPath.read(record, "$.blockedAt")))
                .isEqualTo(Instant.parse(JsonPath.read(body(destroyed), "$[0].blockedAt")));
        assertThat(record).doesNotContain("Ana").doesNotContain("Prueba").doesNotContain("Tapir");
        // It is the record reapply_patient_destruction reads after a restore: it parses, and the database already has
        // it.
        assertThat(owner(
                        CLINIC_A,
                        "SELECT reapply_patient_destruction(?, ?, ?, ?::jsonb)",
                        CLINIC_A,
                        id(erasure),
                        UUID.fromString(JsonPath.read(record, "$.patientId")),
                        record))
                .containsExactly("ALREADY_DONE");
        assertThat(JsonPath.<String>read(body(destroyed), "$[0].destroyedBy")).isEqualTo(ADMIN.toString());
        assertThat(JsonPath.<Integer>read(body(destroyed), "$[0].blockingMonths"))
                .isEqualTo(1);
        // The clinic's only patient: none of its tables keeps a row.
        for (String table : List.of("patient", "allergy", "allergy_version", "patient_status_change")) {
            assertThat(owner(CLINIC_A, "SELECT count(*) FROM " + table))
                    .as(table)
                    .containsExactly("0");
        }
        assertThat(owner(CLINIC_A, "SELECT destroyed_by::text FROM patient_erasure WHERE id = ?", id(erasure)))
                .containsExactly(ADMIN.toString());
        assertThat(AuditLogDatabase.entries(CLINIC_A, id(patient)))
                .filteredOn(entry -> "DELETE".equals(entry.action()))
                .extracting(StoredEntry::actorId, StoredEntry::entityType, StoredEntry::details)
                .containsExactly(tuple(
                        ADMIN,
                        "PATIENT",
                        "{\"erasure\": \"" + erasure
                                + "\", \"subtype\": \"PATIENT_DESTROYED\", \"legalBasis\": \"RETENTION_EXPIRED\"}"));
        assertThat(JsonPath.<List<String>>read(body(get(ERASURES + "/blocked", ADMIN, CLINIC_A)), "$[*]"))
                .isEmpty();
        assertThat(destroy(ADMIN, CLINIC_A, patient)).hasStatus(HttpStatus.NOT_FOUND);
    }

    /** Without a blocking period, before it ends or with an active legal hold, nobody is destroyed. */
    @Test
    void nobodyIsDestroyedBeforeThePeriodEndsWithoutOneOrWithAHold() throws SQLException {
        String patient = oldPatient("Ana");
        assertThat(block(ADMIN, CLINIC_A, patient)).hasStatusOk();

        assertThat(JsonPath.<Object>read(body(get(ERASURES + "/blocked", ADMIN, CLINIC_A)), "$[0].destroyableFrom"))
                .isNull();
        assertThat(destroy(ADMIN, CLINIC_A, patient))
                .hasStatus(HttpStatus.CONFLICT)
                .bodyJson()
                .extractingPath("$.title")
                .isEqualTo("Paciente no destruible todavía");

        setBlockingMonths(12);
        assertThat(JsonPath.<Boolean>read(body(get(ERASURES + "/blocked", ADMIN, CLINIC_A)), "$[0].destroyable"))
                .isFalse();
        assertThat(destroy(ADMIN, CLINIC_A, patient)).hasStatus(HttpStatus.CONFLICT);

        blockedMonthsAgo(patient, 13);
        placeHold(patient);
        MvcTestResult listed = get(ERASURES + "/blocked", ADMIN, CLINIC_A);
        assertThat(JsonPath.<Boolean>read(body(listed), "$[0].held")).isTrue();
        assertThat(JsonPath.<Boolean>read(body(listed), "$[0].destroyable")).isFalse();
        assertThat(destroy(ADMIN, CLINIC_A, patient)).hasStatus(HttpStatus.CONFLICT);

        assertThat(owner(CLINIC_A, "SELECT id::text FROM patient WHERE id = ?", id(patient)))
                .containsExactly(patient);
    }

    @Test
    void onlyBlockedPatientsOfTheActiveClinicAreDestroyed() throws SQLException {
        String inUse = oldPatient("Ana");
        String blocked = oldPatient("Bea");
        assertThat(block(ADMIN, CLINIC_A, blocked)).hasStatusOk();
        setBlockingMonths(1);
        blockedMonthsAgo(blocked, 2);

        assertThat(destroy(ADMIN, CLINIC_A, inUse)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(destroy(ADMIN_B, CLINIC_B, blocked)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(JsonPath.<List<String>>read(body(get(ERASURES + "/blocked", ADMIN_B, CLINIC_B)), "$[*]"))
                .isEmpty();
        NOT_ADMINS.forEach((role, user) -> {
            assertForbidden(get(ERASURES + "/blocked", user, CLINIC_A));
            assertForbidden(destroy(user, CLINIC_A, blocked));
        });
        // All or nothing: the patient in use stops the destruction of the blocked one.
        assertThat(destroy(ADMIN, CLINIC_A, blocked, inUse)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(owner(
                        CLINIC_A,
                        "SELECT id::text FROM patient WHERE id IN (?, ?) ORDER BY record_number",
                        id(inUse),
                        id(blocked)))
                .containsExactly(inUse, blocked);
    }

    /** A failure of the storage while deleting the objects undoes the destruction: the patient stays blocked. */
    @Test
    void nobodyIsDestroyedIfTheStorageFailsDeletingTheirObjects() throws SQLException {
        assertTheStorageFailureRollsTheDestructionBack(() -> patientStorage.failingDeletion(true));
    }

    /**
     * The same if the records could not be stored: the records of the whole batch go first and the objects last, so
     * no patient loses a file while their rows come back.
     */
    @Test
    void nobodyIsDestroyedIfTheStorageFailsStoringTheRecord() throws SQLException {
        assertTheStorageFailureRollsTheDestructionBack(() -> patientStorage.failingRecords(true));
    }

    /** The same if the storage kept the record but its answer was lost: that record is withdrawn too. */
    @Test
    void nobodyIsDestroyedIfTheStorageKeepsTheRecordButFails() throws SQLException {
        assertTheStorageFailureRollsTheDestructionBack(() -> patientStorage.failingAfterStoring(true));
    }

    /**
     * The records already stored are withdrawn: a patient who stays blocked has no record that a reapplication after
     * a restore could apply (ADR 0039).
     */
    private void assertTheStorageFailureRollsTheDestructionBack(Runnable failure) throws SQLException {
        String patient = oldPatient("Ana");
        addAllergy(patient);
        String other = oldPatient("Bea");
        assertThat(block(ADMIN, CLINIC_A, patient, other)).hasStatusOk();
        setBlockingMonths(1);
        blockedMonthsAgo(patient, 2);
        blockedMonthsAgo(other, 2);
        StorageKey object = storeDocument(CLINIC_A, other);
        failure.run();

        MvcTestResult failed = destroy(ADMIN, CLINIC_A, patient, other);

        assertThat(failed).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
        // A problem without what the storage said, nor who: the cause is in the log, with identifiers.
        assertThat(body(failed))
                .doesNotContain("Made to fail")
                .doesNotContain(patient)
                .doesNotContain(other);
        // All or nothing: both patients stay blocked, with every row, and nothing is marked destroyed.
        assertThat(owner(CLINIC_A, "SELECT count(*) FROM patient WHERE blocked_at IS NOT NULL"))
                .containsExactly("2");
        assertThat(owner(CLINIC_A, "SELECT count(*) FROM allergy")).containsExactly("1");
        assertThat(owner(CLINIC_A, "SELECT count(*) FROM patient_erasure WHERE destroyed_at IS NOT NULL"))
                .containsExactly("0");
        assertThat(AuditLogDatabase.entries(CLINIC_A, id(patient)))
                .filteredOn(entry -> "DELETE".equals(entry.action()))
                .isEmpty();
        // No object was deleted: the deletion is the last step of all.
        assertThat(patientStorage.erased()).isEmpty();
        assertThat(documents.objects()).containsKey(object);
        assertThat(patientStorage.recordKeys()).isEmpty();
        assertThat(JsonPath.<List<Boolean>>read(body(get(ERASURES + "/blocked", ADMIN, CLINIC_A)), "$[*].destroyable"))
                .containsExactly(true, true);

        // Repeating it once the storage works again destroys them: what is not there any more is no error.
        patientStorage.clear();
        assertThat(destroy(ADMIN, CLINIC_A, patient, other)).hasStatusOk();
        assertThat(owner(CLINIC_A, "SELECT count(*) FROM patient")).containsExactly("0");
        assertThat(documents.objects()).doesNotContainKey(object);
        assertThat(patientStorage.recordKeys()).hasSize(2);
    }

    /**
     * The transaction can still roll back after the storage steps, as when the commit fails: the records stored by that
     * attempt are withdrawn then too.
     */
    @Test
    void aRollbackAfterTheStorageStepsWithdrawsTheRecordsToo() throws SQLException {
        String patient = oldPatient("Ana");
        assertThat(block(ADMIN, CLINIC_A, patient)).hasStatusOk();
        setBlockingMonths(1);
        blockedMonthsAgo(patient, 2);

        TestSecurityContext.runAs(
                ADMIN,
                List.of(ClinicRole.ADMIN_CLINICA.name()),
                () -> TenantContext.runAs(
                        CLINIC_A,
                        () -> transaction.executeWithoutResult(status -> {
                            erasureService.destroy(List.of(UUID.fromString(patient)));
                            assertThat(patientStorage.recordKeys()).hasSize(1);
                            status.setRollbackOnly();
                        })));

        assertThat(patientStorage.recordKeys()).isEmpty();
        assertThat(owner(CLINIC_A, "SELECT count(*) FROM patient WHERE blocked_at IS NOT NULL"))
                .containsExactly("1");
    }

    /**
     * Between the rollback and the withdrawal, another confirmation can destroy the same patient and commit: its record
     * has the same key, and it stays. Here the other confirmation runs right after the rollback, before the
     * withdrawal, as a request that was waiting for the patient's lock would.
     */
    @Test
    void theRecordOfADestructionThatCommittedMeanwhileIsNotWithdrawn() throws SQLException {
        String patient = oldPatient("Ana");
        assertThat(block(ADMIN, CLINIC_A, patient)).hasStatusOk();
        setBlockingMonths(1);
        blockedMonthsAgo(patient, 2);
        TransactionTemplate requiresNew = new TransactionTemplate(transactionManager);
        requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        TestSecurityContext.runAs(
                ADMIN,
                List.of(ClinicRole.ADMIN_CLINICA.name()),
                () -> TenantContext.runAs(
                        CLINIC_A,
                        () -> transaction.executeWithoutResult(status -> {
                            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                                @Override
                                public void afterCompletion(int completion) {
                                    requiresNew.executeWithoutResult(
                                            other -> erasureService.destroy(List.of(UUID.fromString(patient))));
                                }
                            });
                            erasureService.destroy(List.of(UUID.fromString(patient)));
                            status.setRollbackOnly();
                        })));

        assertThat(owner(CLINIC_A, "SELECT count(*) FROM patient")).containsExactly("0");
        assertThat(patientStorage.recordKeys()).hasSize(1);
    }

    /**
     * A record that cannot be withdrawn either stays, and the log names its key, with the clinic, to delete it by hand.
     * The answer is still the failure of the storage, and the other records are still withdrawn.
     */
    @Test
    void aRecordThatCannotBeWithdrawnIsNamedInTheLog(CapturedOutput output) throws SQLException {
        String patient = oldPatient("Ana");
        assertThat(block(ADMIN, CLINIC_A, patient)).hasStatusOk();
        setBlockingMonths(1);
        blockedMonthsAgo(patient, 2);
        patientStorage.failingDeletion(true);
        patientStorage.failingWithdrawal(true);

        MvcTestResult failed = destroy(ADMIN, CLINIC_A, patient);

        assertThat(failed).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(patientStorage.recordKeys()).hasSize(1);
        String key = patientStorage.recordKeys().getFirst();
        assertThat(key).startsWith(CLINIC_A + "/erasures/");
        assertThat(output.getAll()).contains("delete " + key + " by hand").doesNotContain("Made to fail");
    }

    // Legal holds

    private static final String HOLD = """
            {"reason":"JUDICIAL_PROCEEDING","note":"Procedimiento inventado 123/2026"}""";

    @Test
    void aHoldIsPlacedListedAndReleasedOnce() throws SQLException {
        String patient = oldPatient("Ana");

        MvcTestResult placed = send(mvc.post().uri(PATIENTS + "/" + patient + "/legal-holds"), ADMIN, CLINIC_A, HOLD);

        assertThat(placed).hasStatus(HttpStatus.CREATED);
        String hold = JsonPath.read(body(placed), "$.id");
        assertThat(JsonPath.<String>read(body(placed), "$.note")).isEqualTo("Procedimiento inventado 123/2026");
        assertThat(owner(CLINIC_A, "SELECT note FROM patient_legal_hold WHERE id = ?", id(hold)))
                .singleElement()
                .asString()
                .startsWith("v")
                .doesNotContain("inventado");

        MvcTestResult released = send(
                mvc.post().uri(PATIENTS + "/" + patient + "/legal-holds/" + hold + "/release"), ADMIN, CLINIC_A, "");
        assertThat(released).hasStatusOk();
        assertThat(JsonPath.<String>read(body(released), "$.releasedBy")).isEqualTo(ADMIN.toString());
        assertThat(send(
                        mvc.post().uri(PATIENTS + "/" + patient + "/legal-holds/" + hold + "/release"),
                        ADMIN,
                        CLINIC_A,
                        ""))
                .hasStatus(HttpStatus.CONFLICT);

        MvcTestResult listed = get(PATIENTS + "/" + patient + "/legal-holds", ADMIN, CLINIC_A);
        assertThat(JsonPath.<List<String>>read(body(listed), "$[*].reason")).containsExactly("JUDICIAL_PROCEEDING");
        // Released: the patient is a candidate again.
        assertThat(JsonPath.<List<String>>read(body(get(ERASURES + "/candidates", ADMIN, CLINIC_A)), "$[*].patientId"))
                .containsExactly(patient);
    }

    @Test
    void aHoldNeedsAReasonAndANote() throws SQLException {
        String patient = oldPatient("Ana");

        assertThat(send(mvc.post().uri(PATIENTS + "/" + patient + "/legal-holds"), ADMIN, CLINIC_A, """
                        {"reason":"CLAIM","note":"  "}"""))
                .hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(send(mvc.post().uri(PATIENTS + "/" + patient + "/legal-holds"), ADMIN, CLINIC_A, """
                        {"note":"Reclamación inventada"}"""))
                .hasStatus(HttpStatus.BAD_REQUEST);
    }

    /** A blocked patient, not yet destroyed, can still be held: the hold stops the destruction. */
    @Test
    void aBlockedPatientCanStillBeHeld() throws SQLException {
        String patient = oldPatient("Ana");
        assertThat(block(ADMIN, CLINIC_A, patient)).hasStatusOk();

        assertThat(send(mvc.post().uri(PATIENTS + "/" + patient + "/legal-holds"), ADMIN, CLINIC_A, HOLD))
                .hasStatus(HttpStatus.CREATED);
        assertThat(JsonPath.<List<String>>read(
                        body(get(PATIENTS + "/" + patient + "/legal-holds", ADMIN, CLINIC_A)), "$[*].reason"))
                .containsExactly("JUDICIAL_PROCEEDING");
    }

    @Test
    void anotherClinicNeitherSeesNorPlacesHolds() throws SQLException {
        String patient = oldPatient("Ana");
        placeHold(patient);

        assertThat(get(PATIENTS + "/" + patient + "/legal-holds", ADMIN_B, CLINIC_B))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(send(mvc.post().uri(PATIENTS + "/" + patient + "/legal-holds"), ADMIN_B, CLINIC_B, HOLD))
                .hasStatus(HttpStatus.NOT_FOUND);
    }

    // Data

    /** An invented patient of clinic A, admitted long ago. */
    private String oldPatient(String name) throws SQLException {
        String patient = newPatient(name);
        owner(CLINIC_A, "UPDATE patient SET created_at = ? WHERE id = ?", Timestamp.from(LONG_AGO), id(patient));
        return patient;
    }

    private String newPatient(String name) {
        MvcTestResult created = send(mvc.post().uri(PATIENTS), RECEPTIONIST, CLINIC_A, """
                {"givenName":"%s","familyName":"Prueba"}""".formatted(name));
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return JsonPath.read(body(created), "$.id");
    }

    private void deactivate(String patient) {
        assertThat(send(mvc.post().uri(PATIENTS + "/" + patient + "/deactivation"), ADMIN, CLINIC_A, """
                        {"reason":"PATIENT_REQUEST"}"""))
                .hasStatus(HttpStatus.NO_CONTENT);
    }

    /** An invented allergy, recorded long ago: the last care stays the admission. */
    private void addAllergy(String patient) throws SQLException {
        assertThat(send(mvc.post().uri(PATIENTS + "/" + patient + "/allergies"), DENTIST, CLINIC_A, """
                        {"substance":"Sustancia inventada Tapir","severity":"MILD","notes":null}"""))
                .hasStatus(HttpStatus.CREATED);
        owner(
                CLINIC_A,
                "UPDATE allergy_version SET created_at = ? WHERE allergy_id IN (SELECT id FROM allergy WHERE patient_id = ?)",
                Timestamp.from(LONG_AGO),
                id(patient));
    }

    /** Written as the owner: the database records changes made by the application's users only. */
    private static void setBlockingMonths(int months) throws SQLException {
        owner(CLINIC_A, "UPDATE clinic_settings SET erasure_blocking_months = ?", months);
    }

    /** Moves the block back: the database stamps it with the time of the transaction that made it. */
    private static void blockedMonthsAgo(String patient, int months) throws SQLException {
        owner(
                CLINIC_A,
                "UPDATE patient_erasure SET blocked_at = now() - make_interval(months => ?) WHERE patient_id = ?",
                months,
                id(patient));
    }

    private void placeHold(String patient) {
        assertThat(send(mvc.post().uri(PATIENTS + "/" + patient + "/legal-holds"), ADMIN, CLINIC_A, HOLD))
                .hasStatus(HttpStatus.CREATED);
    }

    /** An appointment of an hour from {@code start}, written as the owner, and its id. */
    private static String appointment(String patient, Instant start, String status) throws SQLException {
        UUID id = UUID.randomUUID();
        owner(
                CLINIC_A,
                "INSERT INTO appointment (id, tenant_id, patient_id, practitioner_role_id, location_id, starts_at,"
                        + " ends_at, status, visit_type, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'CHECK_UP', now(), now())",
                id,
                CLINIC_A,
                id(patient),
                PRACTITIONER,
                ROOM,
                Timestamp.from(start),
                Timestamp.from(start.plus(1, ChronoUnit.HOURS)),
                status);
        return id.toString();
    }

    /** A document's content of {@code patient} in the storage, as an upload leaves it. */
    private StorageKey storeDocument(UUID clinic, String patient) {
        byte[] content = {1, 2, 3};
        StorageKey key = TenantContext.callAs(clinic, () -> StorageKey.forDocument(id(patient), UUID.randomUUID()));
        TenantContext.runAs(
                clinic, () -> documents.store(key, new ByteArrayInputStream(content), content.length, "image/png"));
        return key;
    }

    private static UUID id(String id) {
        return UUID.fromString(id);
    }

    /** Runs {@code sql} as the owner in {@code clinic}: the rows of a query, as text, or none. */
    private static List<String> owner(UUID clinic, String sql, Object... parameters) throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner()) {
            try (PreparedStatement statement =
                    connection.prepareStatement("SELECT set_config('app.tenant_id', ?, false)")) {
                statement.setString(1, clinic.toString());
                statement.execute();
            }
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                for (int i = 0; i < parameters.length; i++) {
                    statement.setObject(i + 1, parameters[i]);
                }
                List<String> rows = new ArrayList<>();
                if (statement.execute()) {
                    try (ResultSet result = statement.getResultSet()) {
                        while (result.next()) {
                            rows.add(result.getString(1));
                        }
                    }
                }
                return rows;
            }
        }
    }

    // Requests

    private MvcTestResult block(UUID user, UUID clinic, String... patients) {
        return send(mvc.post().uri(ERASURES + "/blocks"), user, clinic, """
                {"patientIds":[%s]}""".formatted(String.join(
                ",",
                List.of(patients).stream().map(patient -> "\"" + patient + "\"").toList())));
    }

    private MvcTestResult destroy(UUID user, UUID clinic, String... patients) {
        return send(mvc.post().uri(ERASURES + "/destructions"), user, clinic, """
                {"patientIds":[%s]}""".formatted(String.join(
                ",",
                List.of(patients).stream().map(patient -> "\"" + patient + "\"").toList())));
    }

    private MvcTestResult get(String uri, UUID user, UUID clinic) {
        return mvc.get()
                .uri(uri)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString())
                .exchange();
    }

    private static MvcTestResult send(
            MockMvcTester.MockMvcRequestBuilder request, UUID user, UUID clinic, String body) {
        return request.header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private static String body(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }
}
