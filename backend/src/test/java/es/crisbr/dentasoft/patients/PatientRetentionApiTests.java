package es.crisbr.dentasoft.patients;

import static es.crisbr.dentasoft.SecurityResponses.assertForbidden;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import com.jayway.jsonpath.JsonPath;
import es.crisbr.dentasoft.IntegrationTest;
import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.TestPostgresConfiguration;
import es.crisbr.dentasoft.TestTokens;
import es.crisbr.dentasoft.audit.AuditLogDatabase;
import es.crisbr.dentasoft.audit.AuditLogDatabase.StoredEntry;
import es.crisbr.dentasoft.identity.ClinicRole;
import es.crisbr.dentasoft.identity.IdentityTestDatabase;
import es.crisbr.dentasoft.patients.persistence.Patient;
import es.crisbr.dentasoft.patients.persistence.PatientRepository;
import es.crisbr.dentasoft.patients.persistence.PatientStatusChange;
import es.crisbr.dentasoft.patients.persistence.PatientStatusChangeRepository;
import es.crisbr.dentasoft.shared.ApiSecurity;
import es.crisbr.dentasoft.tenancy.TenancyTestDatabase;
import es.crisbr.dentasoft.tenancy.TenantContext;
import es.crisbr.dentasoft.tenancy.persistence.ClinicSettings;
import es.crisbr.dentasoft.tenancy.persistence.ClinicSettingsRepository;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The retention period of a patient through {@code GET /api/v1/clinic/patients/{id}/retention}, with real tokens and
 * the active clinic checked on every request (M04-T05, ADR 0029).
 *
 * <ul>
 *   <li>The last care is the latest of the last clinical change and the admission, as a day of the clinic's time zone.
 *   <li>The records could be deleted from the last care plus the clinic's retention period; nothing is deleted.
 *   <li>Only {@code ADMIN_CLINICA}, for deactivated patients too; nothing crosses clinics.
 * </ul>
 *
 * <p>Every value is invented. Dates in the past are written straight to the database as its owner: the application
 * stamps every row with the current time.
 */
@IntegrationTest
@AutoConfigureMockMvc
class PatientRetentionApiTests {

    private static final String PATH = "/api/v1/clinic/patients";

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d5a1");
    private static final UUID RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d5a2");
    private static final UUID DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d5a3");
    private static final UUID HYGIENIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d5a4");
    private static final UUID BILLING = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d5a5");
    private static final UUID ADMIN_B = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d5b1");
    private static final List<UUID> USERS = List.of(ADMIN, RECEPTIONIST, DENTIST, HYGIENIST, BILLING, ADMIN_B);

    /** Every role of the clinic but its administrator: none of them reads the retention period. */
    private static final Map<String, UUID> WITHOUT_ACCESS =
            Map.of("ODONTOLOGO", DENTIST, "HIGIENISTA", HYGIENIST, "RECEPCION", RECEPTIONIST, "FACTURACION", BILLING);

    /** 23:30 UTC on 10 March 2026: already 11 March in Madrid (UTC+1). */
    private static final Instant LATE_EVENING_UTC = Instant.parse("2026-03-10T23:30:00Z");

    /** Long before any clinical change of the tests. */
    private static final Instant LONG_AGO = Instant.parse("2020-01-15T10:00:00Z");

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private PatientRepository patients;

    @Autowired
    private PatientStatusChangeRepository statusChanges;

    @Autowired
    private ClinicSettingsRepository settings;

    @Autowired
    private TransactionTemplate transaction;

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
        // The platform creates each clinic with its settings (M01-T05); clinic A keeps records 15 years.
        createSettings(CLINIC_A, 15);
        createSettings(CLINIC_B, null);
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of(
                "allergy_version",
                "medical_history_version",
                "allergy",
                "medical_history",
                "patient_contact",
                "patient_status_change",
                "patient",
                "patient_record_counter",
                "clinic_settings",
                "clinic_membership"));
        IdentityTestDatabase.deleteUsers(USERS);
    }

    // Last care

    /** Without clinical data, the last care is the admission, on the day it was in Madrid. */
    @Test
    void withoutClinicalDataTheLastCareIsTheAdmissionInTheClinicsTimeZone() throws SQLException {
        String patient = newPatient();
        setPatientCreatedAt(patient, LATE_EVENING_UTC);

        MvcTestResult result = retention(ADMIN, CLINIC_A, patient);

        assertThat(result).hasStatus(HttpStatus.OK);
        String body = body(result);
        assertThat(JsonPath.<String>read(body, "$.lastCareDate")).isEqualTo("2026-03-11");
        assertThat(JsonPath.<String>read(body, "$.lastCareSource")).isEqualTo("PATIENT_CREATED");
        assertThat(JsonPath.<Integer>read(body, "$.retentionYears")).isEqualTo(15);
        assertThat(JsonPath.<String>read(body, "$.eligibleFrom")).isEqualTo("2041-03-11");
    }

    /** A later change of the allergies is the last care, also on its Madrid day (UTC+2 in summer). */
    @Test
    void aLaterAllergyChangeIsTheLastCare() throws SQLException {
        String patient = newPatient();
        setPatientCreatedAt(patient, LONG_AGO);
        String allergy = addAllergy(patient);
        setClinicalChangeAt("allergy_version", "allergy_id", allergy, Instant.parse("2024-06-30T22:30:00Z"));

        String body = body(retention(ADMIN, CLINIC_A, patient));

        assertThat(JsonPath.<String>read(body, "$.lastCareDate")).isEqualTo("2024-07-01");
        assertThat(JsonPath.<String>read(body, "$.lastCareSource")).isEqualTo("CLINICAL_RECORD");
        assertThat(JsonPath.<String>read(body, "$.eligibleFrom")).isEqualTo("2039-07-01");
    }

    /** The latest of the medical history and the allergies counts, whichever it is. */
    @Test
    void theLatestClinicalChangeCounts() throws SQLException {
        String patient = newPatient();
        setPatientCreatedAt(patient, LONG_AGO);
        String allergy = addAllergy(patient);
        setClinicalChangeAt("allergy_version", "allergy_id", allergy, Instant.parse("2024-06-30T10:00:00Z"));
        String history = saveHistory(patient);
        setClinicalChangeAt(
                "medical_history_version", "medical_history_id", history, Instant.parse("2025-02-01T12:00:00Z"));

        String body = body(retention(ADMIN, CLINIC_A, patient));

        assertThat(JsonPath.<String>read(body, "$.lastCareDate")).isEqualTo("2025-02-01");
        assertThat(JsonPath.<String>read(body, "$.lastCareSource")).isEqualTo("CLINICAL_RECORD");
        assertThat(JsonPath.<String>read(body, "$.eligibleFrom")).isEqualTo("2040-02-01");
    }

    /** A clinic without a period of its own keeps records for the platform's minimum, 5 years. */
    @Test
    void aClinicWithoutAPeriodOfItsOwnUsesThePlatformsMinimum() throws SQLException {
        String patient = idOf(
                send(mvc.post().uri(PATH), ADMIN_B, CLINIC_B, "{\"givenName\":\"Eva\",\"familyName\":\"Prueba\"}"));
        setPatientCreatedAt(CLINIC_B, patient, LATE_EVENING_UTC);

        String body = body(retention(ADMIN_B, CLINIC_B, patient));

        assertThat(JsonPath.<Integer>read(body, "$.retentionYears")).isEqualTo(5);
        assertThat(JsonPath.<String>read(body, "$.eligibleFrom")).isEqualTo("2031-03-11");
    }

    // Deactivated patients

    /** Deactivated patients are still kept, so their administrator sees their retention period; nothing changes. */
    @Test
    void theAdministratorSeesTheRetentionOfADeactivatedPatient() throws SQLException {
        String patient = newPatient();
        setPatientCreatedAt(patient, LATE_EVENING_UTC);
        deactivate(patient);
        String stored = TenancyTestDatabase.storedRow("patient", CLINIC_A, UUID.fromString(patient))
                .orElseThrow();

        MvcTestResult result = retention(ADMIN, CLINIC_A, patient);

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(JsonPath.<String>read(body(result), "$.lastCareDate")).isEqualTo("2026-03-11");
        assertThat(TenancyTestDatabase.storedRow("patient", CLINIC_A, UUID.fromString(patient)))
                .contains(stored);
    }

    // Roles

    @Test
    void onlyTheClinicsAdministratorReadsIt() {
        String patient = newPatient();

        assertThat(retention(ADMIN, CLINIC_A, patient)).hasStatus(HttpStatus.OK);
        WITHOUT_ACCESS.forEach((role, user) -> {
            MvcTestResult attempt = retention(user, CLINIC_A, patient);
            assertForbidden(attempt);
            assertThat(body(attempt)).as(role).doesNotContain("lastCareDate");
        });
    }

    // Clinics

    @Test
    void anotherClinicsPatientOrAnUnknownOneIsNotFound() {
        String patient = newPatient();

        MvcTestResult fromB = retention(ADMIN_B, CLINIC_B, patient);
        assertThat(fromB)
                .hasStatus(HttpStatus.NOT_FOUND)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .extractingPath("$.title")
                .isEqualTo("Paciente no encontrado");
        assertThat(retention(ADMIN, CLINIC_A, UUID.randomUUID().toString())).hasStatus(HttpStatus.NOT_FOUND);
        // Not a member of clinic A: the clinic header alone opens nothing.
        assertForbidden(retention(ADMIN_B, CLINIC_A, patient));
    }

    // Audit

    @Test
    void readsAndDenialsAreAuditedWithTheirOwnType() throws SQLException {
        String patient = newPatient();

        retention(ADMIN, CLINIC_A, patient);
        retention(DENTIST, CLINIC_A, patient);

        assertThat(AuditLogDatabase.entries(CLINIC_A, UUID.fromString(patient)))
                .extracting(StoredEntry::action, StoredEntry::entityType, StoredEntry::outcome, StoredEntry::actorId)
                .contains(
                        tuple("READ", "PATIENT_RETENTION", "SUCCESS", ADMIN),
                        tuple("READ", "PATIENT_RETENTION", "DENIED", DENTIST));
    }

    // Data

    private void createSettings(UUID clinic, Integer retentionYears) {
        TenantContext.runAs(
                clinic,
                () -> transaction.executeWithoutResult(status -> {
                    ClinicSettings created = new ClinicSettings(ClinicSettings.DEFAULT_APPOINTMENT_MINUTES);
                    created.setRetentionYears(retentionYears);
                    settings.save(created);
                }));
    }

    private void deactivate(String patient) {
        TenantContext.runAs(
                CLINIC_A,
                () -> transaction.executeWithoutResult(status -> {
                    Patient stored = patients.findById(UUID.fromString(patient)).orElseThrow();
                    stored.deactivate(Instant.now());
                    statusChanges.save(PatientStatusChange.deactivation(
                            stored.getId(), PatientDeactivationReason.DUPLICATE, stored.getVersion() + 1));
                    patients.save(stored);
                }));
    }

    private static void setPatientCreatedAt(String patient, Instant when) throws SQLException {
        setPatientCreatedAt(CLINIC_A, patient, when);
    }

    private static void setPatientCreatedAt(UUID clinic, String patient, Instant when) throws SQLException {
        asOwner(clinic, "UPDATE patient SET created_at = ? WHERE id = ?", when, patient);
    }

    /** Dates every version of one medical history or allergy of clinic A at {@code when}. */
    private static void setClinicalChangeAt(String table, String column, String id, Instant when) throws SQLException {
        asOwner(CLINIC_A, "UPDATE %s SET created_at = ? WHERE %s = ?".formatted(table, column), when, id);
    }

    private static void asOwner(UUID clinic, String sql, Instant when, String id) throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner()) {
            try (PreparedStatement statement =
                    connection.prepareStatement("SELECT set_config('app.tenant_id', ?, false)")) {
                statement.setString(1, clinic.toString());
                statement.execute();
            }
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setTimestamp(1, Timestamp.from(when));
                statement.setObject(2, UUID.fromString(id));
                assertThat(statement.executeUpdate()).as(sql).isPositive();
            }
        }
    }

    // Requests

    /** A new invented patient of clinic A, admitted by its receptionist. */
    private String newPatient() {
        return idOf(send(
                mvc.post().uri(PATH), RECEPTIONIST, CLINIC_A, "{\"givenName\":\"Ana\",\"familyName\":\"Prueba\"}"));
    }

    /** Adds an invented allergy through the clinical API and returns its id. */
    private String addAllergy(String patient) {
        return idOf(send(
                mvc.post().uri(PATH + "/" + patient + "/allergies"),
                DENTIST,
                CLINIC_A,
                "{\"substance\":\"Sustancia inventada Tapir\",\"severity\":\"MILD\",\"notes\":null}"));
    }

    /** Records an invented medical history through the clinical API and returns its id. */
    private String saveHistory(String patient) {
        MvcTestResult saved = send(
                mvc.put().uri(PATH + "/" + patient + "/medical-history"),
                DENTIST,
                CLINIC_A,
                "{\"conditions\":\"Antecedente inventado Okapi\",\"medications\":null,\"version\":null}");
        assertThat(saved).hasStatus(HttpStatus.OK);
        return JsonPath.read(body(saved), "$.id");
    }

    private MvcTestResult retention(UUID user, UUID clinic, String patient) {
        return mvc.get()
                .uri(PATH + "/" + patient + "/retention")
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

    private static String idOf(MvcTestResult created) {
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return JsonPath.read(body(created), "$.id");
    }

    private static String body(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }
}
