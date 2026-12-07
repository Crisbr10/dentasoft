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
import es.crisbr.dentasoft.patients.persistence.Allergy;
import es.crisbr.dentasoft.patients.persistence.ClinicalChange;
import es.crisbr.dentasoft.patients.persistence.ClinicalHistoryRecorder;
import es.crisbr.dentasoft.patients.persistence.MedicalHistory;
import es.crisbr.dentasoft.patients.persistence.PatientContact;
import es.crisbr.dentasoft.patients.persistence.PatientContactRepository;
import es.crisbr.dentasoft.shared.ApiSecurity;
import es.crisbr.dentasoft.tenancy.TenancyTestDatabase;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Deactivating and reactivating patients, and who still sees them (M04-T05, ADR 0029), with real tokens and the active
 * clinic checked on every request.
 *
 * <ul>
 *   <li>{@code ADMIN_CLINICA} and {@code RECEPCION} deactivate; only {@code ADMIN_CLINICA} reactivates; each change
 *       has a reason from a closed list, is stored in {@code patient_status_change} and is audited.
 *   <li>A deactivation changes nothing but the patient's status: clinical data, contacts and consents stay as they were.
 *   <li>Only {@code ADMIN_CLINICA} finds a deactivated patient, and only by asking for them; every other role gets a 404
 *       on every route of that patient. Nobody reads or changes their clinical data.
 *   <li>A new patient with the document of a deactivated one is refused, without telling anything about the latter.
 * </ul>
 *
 * <p>Every value is invented: the documents are NIEs with small numbers, never a real person's.
 */
@IntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class PatientStatusApiTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000035a1");
    private static final UUID RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000035a2");
    private static final UUID DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000035a3");
    private static final UUID HYGIENIST = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000035a4");
    private static final UUID BILLING = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000035a5");
    /** The dentist who owns clinic A: ADMIN_CLINICA and ODONTOLOGO (M02-T13). */
    private static final UUID OWNER_DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000035a6");

    private static final UUID ADMIN_B = UUID.fromString("5f0c2b1e-0000-4000-8000-0000000035b1");

    private static final List<UUID> USERS =
            List.of(ADMIN, RECEPTIONIST, DENTIST, HYGIENIST, BILLING, OWNER_DENTIST, ADMIN_B);

    private static final Map<String, UUID> BY_ROLE = Map.of(
            "ADMIN_CLINICA", ADMIN,
            "RECEPCION", RECEPTIONIST,
            "ODONTOLOGO", DENTIST,
            "HIGIENISTA", HYGIENIST,
            "FACTURACION", BILLING,
            "ADMIN_CLINICA+ODONTOLOGO", OWNER_DENTIST);

    private static final String PATH = "/api/v1/clinic/patients";
    private static final String TEXTS = "/api/v1/clinic/consent-texts";

    /** Old enough to consent on their own: a grant needs no guardian. */
    private static final String ADULT = "1980-01-01";

    /** Invented values, unusual enough that they appear somewhere only if something put them there. */
    private static final String GIVEN_NAME = "Zoraida";

    private static final String FAMILY_NAME = "Baja Inventada";
    private static final String CONDITIONS = "Antecedente inventado Narval-35";
    private static final String SUBSTANCE = "Sustancia inventada Okapi-35";

    /** The tables a deactivation must not touch, with the patient's rows of each. */
    private static final List<String> UNTOUCHED = List.of(
            "medical_history",
            "medical_history_version",
            "allergy",
            "allergy_version",
            "patient_contact",
            "consent_record");

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private ClinicalHistoryRecorder recorder;

    @Autowired
    private PatientContactRepository contacts;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JsonMapper json;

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
        IdentityTestDatabase.insertMembership(
                CLINIC_A, OWNER_DENTIST, Set.of(ClinicRole.ADMIN_CLINICA, ClinicRole.ODONTOLOGO), true);
        IdentityTestDatabase.insertMembership(CLINIC_B, ADMIN_B, ClinicRole.ADMIN_CLINICA, true);
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of(
                "consent_record",
                "consent_text",
                "allergy_version",
                "medical_history_version",
                "allergy",
                "medical_history",
                "patient_contact",
                "patient_status_change",
                "patient",
                "patient_record_counter",
                "clinic_membership"));
        IdentityTestDatabase.deleteUsers(USERS);
    }

    // Deactivation and reactivation

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN_CLINICA", "RECEPCION"})
    void administratorsAndReceptionDeactivate(String role) throws SQLException {
        UUID user = BY_ROLE.get(role);
        String patient = newPatient(null);

        MvcTestResult deactivated = deactivate(user, CLINIC_A, patient, "DECEASED");

        assertThat(deactivated).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(body(deactivated)).isEmpty();
        assertThat(statusChanges(patient))
                .extracting(StoredChange::action, StoredChange::reason, StoredChange::createdBy)
                .containsExactly(tuple("DEACTIVATED", "DECEASED", user));
        assertThat(get(RECEPTIONIST, CLINIC_A, PATH + "/" + patient)).hasStatus(HttpStatus.NOT_FOUND);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ODONTOLOGO", "HIGIENISTA", "FACTURACION"})
    void otherRolesDoNotDeactivate(String role) throws SQLException {
        String patient = newPatient(null);

        assertForbidden(deactivate(BY_ROLE.get(role), CLINIC_A, patient, "DECEASED"));

        assertThat(statusChanges(patient)).isEmpty();
        assertThat(get(RECEPTIONIST, CLINIC_A, PATH + "/" + patient)).hasStatus(HttpStatus.OK);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RECEPCION", "ODONTOLOGO", "HIGIENISTA", "FACTURACION"})
    void onlyAdministratorsReactivate(String role) throws SQLException {
        String patient = newPatient(null);
        deactivate(RECEPTIONIST, CLINIC_A, patient, "PATIENT_REQUEST");

        assertForbidden(reactivate(BY_ROLE.get(role), CLINIC_A, patient, "PATIENT_RETURNED"));

        assertThat(statusChanges(patient)).extracting(StoredChange::action).containsExactly("DEACTIVATED");
    }

    /** The reactivated patient is exactly as they were: the same data, two versions later. */
    @Test
    void anAdministratorReactivates() throws SQLException {
        String patient = newPatient(ADULT);
        Map<String, Object> before = details(RECEPTIONIST, patient);
        deactivate(RECEPTIONIST, CLINIC_A, patient, "ENTERED_IN_ERROR");

        MvcTestResult reactivated = reactivate(ADMIN, CLINIC_A, patient, "DEACTIVATED_IN_ERROR");

        assertThat(reactivated).hasStatus(HttpStatus.OK);
        assertThat(reactivated).bodyJson().extractingPath("$.version").isEqualTo(2);
        assertThat(reactivated).bodyJson().extractingPath("$.deactivatedAt").isNull();
        assertThat(reactivated)
                .bodyJson()
                .extractingPath("$.deactivationReason")
                .isNull();
        Map<String, Object> after = details(RECEPTIONIST, patient);
        assertThat(withoutVersion(after)).isEqualTo(withoutVersion(before));
        assertThat(statusChanges(patient))
                .extracting(StoredChange::action, StoredChange::reason, StoredChange::createdBy, StoredChange::version)
                .containsExactly(
                        tuple("DEACTIVATED", "ENTERED_IN_ERROR", RECEPTIONIST, 1L),
                        tuple("REACTIVATED", "DEACTIVATED_IN_ERROR", ADMIN, 2L));
    }

    @Test
    void aPatientIsNotDeactivatedOrReactivatedTwice() throws SQLException {
        String patient = newPatient(null);
        deactivate(ADMIN, CLINIC_A, patient, "DUPLICATE");

        MvcTestResult again = deactivate(ADMIN, CLINIC_A, patient, "TRANSFERRED");
        assertThat(again).hasStatus(HttpStatus.CONFLICT).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(again).bodyJson().extractingPath("$.title").isEqualTo("Cambio de estado no válido");
        assertThat(again).bodyJson().extractingPath("$.detail").isEqualTo("El paciente ya está dado de baja.");
        // Reception does not see deactivated patients: for them the patient does not exist.
        assertThat(deactivate(RECEPTIONIST, CLINIC_A, patient, "TRANSFERRED")).hasStatus(HttpStatus.NOT_FOUND);

        reactivate(ADMIN, CLINIC_A, patient, "PATIENT_RETURNED");
        MvcTestResult reactivatedAgain = reactivate(ADMIN, CLINIC_A, patient, "PATIENT_RETURNED");
        assertThat(reactivatedAgain).hasStatus(HttpStatus.CONFLICT);
        assertThat(reactivatedAgain).bodyJson().extractingPath("$.detail").isEqualTo("El paciente ya está activo.");

        assertThat(statusChanges(patient))
                .extracting(StoredChange::action, StoredChange::reason)
                .containsExactly(tuple("DEACTIVATED", "DUPLICATE"), tuple("REACTIVATED", "PATIENT_RETURNED"));
    }

    /** Closed lists: no reason, an unknown one, a position or the other action's reason is a 400. */
    @Test
    void reasonsAreClosedLists() throws SQLException {
        String patient = newPatient(null);

        for (String body : List.of(
                "{}",
                "{\"reason\":null}",
                "{\"reason\":\"OTRO\"}",
                "{\"reason\":1}",
                "{\"reason\":\"PATIENT_RETURNED\"}")) {
            assertThat(send(mvc.post().uri(PATH + "/" + patient + "/deactivation"), ADMIN, CLINIC_A, body))
                    .as(body)
                    .hasStatus(HttpStatus.BAD_REQUEST);
        }
        deactivate(ADMIN, CLINIC_A, patient, "DUPLICATE");
        for (String body : List.of("{}", "{\"reason\":\"OTRO\"}", "{\"reason\":0}", "{\"reason\":\"DUPLICATE\"}")) {
            assertThat(send(mvc.post().uri(PATH + "/" + patient + "/reactivation"), ADMIN, CLINIC_A, body))
                    .as(body)
                    .hasStatus(HttpStatus.BAD_REQUEST);
        }
        assertThat(statusChanges(patient)).hasSize(1);
    }

    @Test
    void statusChangesAreAudited() throws SQLException {
        String patient = newPatient(null);

        deactivate(RECEPTIONIST, CLINIC_A, patient, "NO_LONGER_ATTENDING");
        reactivate(ADMIN, CLINIC_A, patient, "PATIENT_RETURNED");

        List<StoredChange> changes = statusChanges(patient);
        assertThat(AuditLogDatabase.entries(CLINIC_A, changes.get(0).id()))
                .extracting(StoredEntry::action, StoredEntry::entityType, StoredEntry::outcome, StoredEntry::actorId)
                .containsExactly(tuple("CREATE", "PATIENT_STATUS_CHANGE", "SUCCESS", RECEPTIONIST));
        assertThat(AuditLogDatabase.entries(CLINIC_A, changes.get(1).id()))
                .extracting(StoredEntry::action, StoredEntry::entityType, StoredEntry::outcome, StoredEntry::actorId)
                .containsExactly(tuple("CREATE", "PATIENT_STATUS_CHANGE", "SUCCESS", ADMIN));
        assertThat(AuditLogDatabase.entries(CLINIC_A, UUID.fromString(patient)))
                .filteredOn(entry -> entry.action().equals("UPDATE"))
                .extracting(StoredEntry::entityType, StoredEntry::actorId)
                .containsExactly(tuple("PATIENT", RECEPTIONIST), tuple("PATIENT", ADMIN));
    }

    /**
     * Clinical data, contacts and consents are not touched: every row of theirs, history tables included, is the same
     * after a deactivation and a reactivation (ADR 0029).
     */
    @Test
    void aDeactivationChangesNothingElse() throws SQLException {
        String patient = newPatient(ADULT);
        storeClinicalData(patient);
        asClinic(
                CLINIC_A,
                () -> contacts.save(new PatientContact(
                        UUID.fromString(patient), PatientContactKind.GUARDIAN, "Contacto inventado")));
        grantConsent(patient);
        Map<String, List<String>> before = rowsOf(patient);
        assertThat(before)
                .allSatisfy((table, rows) -> assertThat(rows).as(table).isNotEmpty());

        assertThat(deactivate(RECEPTIONIST, CLINIC_A, patient, "TRANSFERRED")).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(rowsOf(patient)).isEqualTo(before);
        assertThat(reactivate(ADMIN, CLINIC_A, patient, "PATIENT_RETURNED")).hasStatus(HttpStatus.OK);

        assertThat(rowsOf(patient)).isEqualTo(before);
        assertThat(get(DENTIST, CLINIC_A, PATH + "/" + patient + "/clinical"))
                .bodyJson()
                .extractingPath("$.allergies[0].substance")
                .isEqualTo(SUBSTANCE);
    }

    @Test
    void anotherClinicsPatientIsNeitherDeactivatedNorReactivated() throws SQLException {
        String patient = newPatient(null);

        assertThat(deactivate(ADMIN_B, CLINIC_B, patient, "DUPLICATE")).hasStatus(HttpStatus.NOT_FOUND);
        deactivate(ADMIN, CLINIC_A, patient, "DUPLICATE");
        assertThat(reactivate(ADMIN_B, CLINIC_B, patient, "PATIENT_RETURNED")).hasStatus(HttpStatus.NOT_FOUND);

        assertThat(statusChanges(patient)).hasSize(1);
    }

    // Who sees deactivated patients

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN_CLINICA", "RECEPCION", "ODONTOLOGO", "HIGIENISTA", "FACTURACION"})
    void searchesLeaveDeactivatedPatientsOutByDefault(String role) {
        String ana = newPatient(null);
        String luis = newPatient(null);
        deactivate(ADMIN, CLINIC_A, ana, "DUPLICATE");

        assertThat(searchIds(BY_ROLE.get(role), "{}")).containsExactly(luis);
        assertThat(searchIds(BY_ROLE.get(role), "{\"status\":\"ACTIVE\"}")).containsExactly(luis);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN_CLINICA", "ADMIN_CLINICA+ODONTOLOGO"})
    void administratorsAskForDeactivatedPatients(String role) {
        UUID admin = BY_ROLE.get(role);
        String ana = newPatient(null);
        String luis = newPatient(null);
        deactivate(ADMIN, CLINIC_A, ana, "DUPLICATE");

        MvcTestResult deactivated = search(admin, "{\"status\":\"DEACTIVATED\"}");
        assertThat(deactivated).hasStatus(HttpStatus.OK);
        assertThat(deactivated)
                .bodyJson()
                .extractingPath("$.content[*].id")
                .asArray()
                .containsExactly(ana);
        assertThat(deactivated)
                .bodyJson()
                .extractingPath("$.content[0].deactivatedAt")
                .isNotNull();
        MvcTestResult all = search(admin, "{\"status\":\"ALL\"}");
        assertThat(all).bodyJson().extractingPath("$.content[*].id").asArray().containsExactlyInAnyOrder(ana, luis);
        assertThat(JsonPath.<List<Object>>read(body(all), "$.content[?(@.id == '" + luis + "')].deactivatedAt"))
                .containsExactly((Object) null);
        assertThat(body(all)).doesNotContain(CONDITIONS, SUBSTANCE);
    }

    /** Asking for deactivated patients without ADMIN_CLINICA is a denied, and audited, read of the list. */
    @ParameterizedTest
    @ValueSource(strings = {"RECEPCION", "ODONTOLOGO", "HIGIENISTA", "FACTURACION"})
    void otherRolesNeverAskForDeactivatedPatients(String role) throws SQLException {
        UUID user = BY_ROLE.get(role);
        String ana = newPatient(null);
        deactivate(ADMIN, CLINIC_A, ana, "DUPLICATE");
        long deniedBefore = deniedListReads(user);

        for (String status : List.of("DEACTIVATED", "ALL")) {
            MvcTestResult refused = search(user, "{\"status\":\"" + status + "\"}");
            assertForbidden(refused);
            assertThat(body(refused)).doesNotContain(ana);
        }

        assertThat(deniedListReads(user) - deniedBefore).isEqualTo(2);
    }

    /** For every role but ADMIN_CLINICA, a deactivated patient does not exist: every route of theirs is a 404. */
    @ParameterizedTest
    @ValueSource(strings = {"RECEPCION", "ODONTOLOGO", "HIGIENISTA", "FACTURACION"})
    void aDeactivatedPatientIsNotFoundByOtherRoles(String role) throws SQLException {
        UUID user = BY_ROLE.get(role);
        String patient = newPatient(ADULT);
        storeClinicalData(patient);
        String text = grantConsent(patient);
        deactivate(ADMIN, CLINIC_A, patient, "DECEASED");

        List<MvcTestResult> attempts = new ArrayList<>(List.of(
                get(user, CLINIC_A, PATH + "/" + patient),
                get(user, CLINIC_A, PATH + "/" + patient + "/consents"),
                get(user, CLINIC_A, PATH + "/" + patient + "/consents/history"),
                send(
                        mvc.post().uri(PATH + "/" + patient + "/consents/revocations"),
                        user,
                        CLINIC_A,
                        "{\"purpose\":\"MARKETING\",\"channel\":\"EMAIL\",\"obtainedVia\":\"PHONE\"}")));
        if (!role.equals("FACTURACION")) {
            attempts.add(send(
                    mvc.put().uri(PATH + "/" + patient),
                    user,
                    CLINIC_A,
                    "{\"givenName\":\"Cambio\",\"familyName\":\"Prueba\",\"version\":1}"));
            attempts.add(send(
                    mvc.post().uri(PATH + "/" + patient + "/consents/grants"),
                    user,
                    CLINIC_A,
                    "{\"purpose\":\"MARKETING\",\"channel\":\"SMS\",\"obtainedVia\":\"IN_PERSON\",\"consentTextId\":\""
                            + text + "\"}"));
        }
        if (role.equals("ODONTOLOGO") || role.equals("HIGIENISTA")) {
            attempts.addAll(clinicalAttempts(user, patient));
        }

        assertThat(attempts).allSatisfy(attempt -> {
            assertThat(attempt).hasStatus(HttpStatus.NOT_FOUND);
            assertThat(attempt).bodyJson().extractingPath("$.title").isEqualTo("Paciente no encontrado");
            assertThat(body(attempt)).doesNotContain(GIVEN_NAME, CONDITIONS, SUBSTANCE);
        });
    }

    /** ADMIN_CLINICA sees the administrative record, with the deactivation, and nothing clinical. */
    @ParameterizedTest
    @ValueSource(strings = {"ADMIN_CLINICA", "ADMIN_CLINICA+ODONTOLOGO"})
    void administratorsSeeTheAdministrativeRecordOfADeactivatedPatient(String role) throws SQLException {
        UUID admin = BY_ROLE.get(role);
        String patient = newPatient(null);
        storeClinicalData(patient);
        assertThat(get(admin, CLINIC_A, PATH + "/" + patient))
                .bodyJson()
                .extractingPath("$.deactivatedAt")
                .isNull();
        deactivate(RECEPTIONIST, CLINIC_A, patient, "DECEASED");

        MvcTestResult record = get(admin, CLINIC_A, PATH + "/" + patient);

        assertThat(record).hasStatus(HttpStatus.OK);
        assertThat(record).bodyJson().extractingPath("$.givenName").isEqualTo(GIVEN_NAME);
        assertThat(record).bodyJson().extractingPath("$.deactivatedAt").isNotNull();
        assertThat(record).bodyJson().extractingPath("$.deactivationReason").isEqualTo("DECEASED");
        assertThat(body(record)).doesNotContain(CONDITIONS, SUBSTANCE, "medicalHistory", "allergies");
        // The record is read-only until it is reactivated.
        assertThat(send(
                        mvc.put().uri(PATH + "/" + patient),
                        admin,
                        CLINIC_A,
                        "{\"givenName\":\"Cambio\",\"familyName\":\"Prueba\",\"version\":1}"))
                .hasStatus(HttpStatus.NOT_FOUND);
    }

    /**
     * Nobody reads or changes a deactivated patient's clinical data, not even a dentist who is also an administrator:
     * only the export reaches it (ADR 0029). An administrator alone is still refused, as for any patient.
     */
    @Test
    void nobodyReadsTheClinicalDataOfADeactivatedPatient() throws SQLException {
        String patient = newPatient(null);
        storeClinicalData(patient);
        deactivate(ADMIN, CLINIC_A, patient, "DECEASED");

        assertThat(clinicalAttempts(OWNER_DENTIST, patient)).allSatisfy(attempt -> {
            assertThat(attempt).hasStatus(HttpStatus.NOT_FOUND);
            assertThat(body(attempt)).doesNotContain(CONDITIONS, SUBSTANCE);
        });
        assertForbidden(get(ADMIN, CLINIC_A, PATH + "/" + patient + "/clinical"));
        assertForbidden(get(ADMIN, CLINIC_A, PATH + "/" + patient + "/clinical/history"));
    }

    // Admissions

    /** The document of a deactivated patient: reactivate them instead. The answer says nothing about them. */
    @Test
    void anAdmissionWithTheDocumentOfADeactivatedPatientIsRefused() throws SQLException {
        String deactivated = idOf(create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", nie(11))));
        deactivate(ADMIN, CLINIC_A, deactivated, "NO_LONGER_ATTENDING");
        int patientsBefore = TenancyTestDatabase.countRows("patient", CLINIC_A);

        for (String document : List.of(nie(11), spaced(nie(11)))) {
            MvcTestResult refused = create(RECEPTIONIST, CLINIC_A, patient("Otra", "Persona", document));

            assertThat(refused).hasStatus(HttpStatus.CONFLICT).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
            assertThat(refused).bodyJson().extractingPath("$.title").isEqualTo("Existe una ficha dada de baja");
            assertThat(refused)
                    .bodyJson()
                    .extractingPath("$.type")
                    .isEqualTo("urn:dentasoft:problem:deactivated-patient-exists");
            assertThat(refused)
                    .bodyJson()
                    .extractingPath("$.detail")
                    .isEqualTo("Ya existe una ficha dada de baja con ese documento en la clínica. Pide a un"
                            + " administrador que la reactive en lugar de crear otra.");
            assertThat(problem(refused).keySet()).isSubsetOf("type", "title", "status", "detail", "instance");
            assertThat(body(refused)).doesNotContain(deactivated, "Ana", "Prueba", nie(11), "recordNumber");
        }
        assertThat(TenancyTestDatabase.countRows("patient", CLINIC_A)).isEqualTo(patientsBefore);
        // Another clinic's deactivated patient is not this clinic's business.
        IdentityTestDatabase.insertMembership(CLINIC_B, RECEPTIONIST, ClinicRole.RECEPCION, true);
        assertThat(create(RECEPTIONIST, CLINIC_B, patient("Otra", "Persona", nie(11))))
                .hasStatus(HttpStatus.CREATED);
        // Once reactivated, the same document is again only a possible duplicate, never a reason to refuse.
        reactivate(ADMIN, CLINIC_A, deactivated, "PATIENT_RETURNED");
        assertThat(create(RECEPTIONIST, CLINIC_A, patient("Otra", "Persona", nie(11))))
                .hasStatus(HttpStatus.CREATED);
    }

    // Logs

    @Test
    void nothingPersonalReachesTheLog(CapturedOutput output) {
        String patient = idOf(create(RECEPTIONIST, CLINIC_A, patient(GIVEN_NAME, FAMILY_NAME, nie(12))));
        deactivate(RECEPTIONIST, CLINIC_A, patient, "DECEASED");
        deactivate(ADMIN, CLINIC_A, patient, "DECEASED");
        create(RECEPTIONIST, CLINIC_A, patient(GIVEN_NAME, FAMILY_NAME, nie(12)));
        search(RECEPTIONIST, "{\"name\":\"" + GIVEN_NAME + "\",\"status\":\"ALL\"}");
        get(RECEPTIONIST, CLINIC_A, PATH + "/" + patient);
        reactivate(ADMIN, CLINIC_A, patient, "PATIENT_RETURNED");

        assertThat(output.getAll()).doesNotContain(GIVEN_NAME, FAMILY_NAME, nie(12));
    }

    // Helpers

    private List<MvcTestResult> clinicalAttempts(UUID user, String patient) {
        return List.of(
                get(user, CLINIC_A, PATH + "/" + patient + "/clinical"),
                get(user, CLINIC_A, PATH + "/" + patient + "/clinical/history"),
                send(
                        mvc.put().uri(PATH + "/" + patient + "/medical-history"),
                        user,
                        CLINIC_A,
                        "{\"conditions\":\"Cambio\",\"version\":0}"),
                send(
                        mvc.post().uri(PATH + "/" + patient + "/allergies"),
                        user,
                        CLINIC_A,
                        "{\"substance\":\"Otra\",\"severity\":\"MILD\"}"));
    }

    /** An invented NIE with its check letter: X, then {@code n} in seven digits. */
    private static String nie(int n) {
        return PatientsApiTests.nie(n);
    }

    private static String spaced(String document) {
        return document.charAt(0) + " " + document.substring(1, 8) + "-" + document.charAt(8);
    }

    private static String patient(String givenName, String familyName, String nationalId) {
        return "{\"givenName\":\"" + givenName + "\",\"familyName\":\"" + familyName + "\""
                + (nationalId == null ? "" : ",\"nationalId\":\"" + nationalId + "\"") + "}";
    }

    /** A new patient of clinic A, admitted by its receptionist; {@code birthDate} may be {@code null}. */
    private String newPatient(String birthDate) {
        String body = "{\"givenName\":\"" + GIVEN_NAME + "\",\"familyName\":\"" + FAMILY_NAME + "\""
                + (birthDate == null ? "" : ",\"birthDate\":\"" + birthDate + "\"") + "}";
        return idOf(create(RECEPTIONIST, CLINIC_A, body));
    }

    private void storeClinicalData(String patientId) {
        asClinic(CLINIC_A, () -> {
            UUID patient = UUID.fromString(patientId);
            MedicalHistory history = new MedicalHistory(patient);
            history.setConditions(CONDITIONS);
            recorder.record(history, ClinicalChange.CREATED);
            return recorder.record(
                    new Allergy(patient, SUBSTANCE, AllergySeverity.SEVERE), ClinicalChange.CREATED, null);
        });
    }

    /** Publishes a reminders text as the administrator, and the receptionist records a grant with it. */
    private String grantConsent(String patient) {
        MvcTestResult published = send(
                mvc.post().uri(TEXTS),
                ADMIN,
                CLINIC_A,
                "{\"purpose\":\"APPOINTMENT_REMINDERS\",\"language\":\"es\",\"body\":\"Texto legal inventado\"}");
        assertThat(published).hasStatus(HttpStatus.CREATED);
        String text = JsonPath.read(body(published), "$.id");
        MvcTestResult granted = send(
                mvc.post().uri(PATH + "/" + patient + "/consents/grants"),
                RECEPTIONIST,
                CLINIC_A,
                "{\"purpose\":\"APPOINTMENT_REMINDERS\",\"channel\":\"EMAIL\",\"obtainedVia\":\"IN_PERSON\","
                        + "\"consentTextId\":\"" + text + "\"}");
        assertThat(granted).hasStatus(HttpStatus.CREATED);
        return text;
    }

    private Map<String, Object> details(UUID user, String patient) {
        MvcTestResult result = get(user, CLINIC_A, PATH + "/" + patient);
        assertThat(result).hasStatus(HttpStatus.OK);
        return problem(result);
    }

    private static Map<String, Object> withoutVersion(Map<String, Object> details) {
        Map<String, Object> copy = new LinkedHashMap<>(details);
        copy.remove("version");
        return copy;
    }

    /** A stored change of status, as the owner sees it. */
    private record StoredChange(UUID id, String action, String reason, UUID createdBy, long version) {}

    private static List<StoredChange> statusChanges(String patient) throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner()) {
            setClinic(connection, CLINIC_A);
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT id, action, reason, created_by, patient_version FROM patient_status_change"
                            + " WHERE patient_id = ? ORDER BY patient_version")) {
                statement.setObject(1, UUID.fromString(patient));
                try (ResultSet rows = statement.executeQuery()) {
                    List<StoredChange> changes = new ArrayList<>();
                    while (rows.next()) {
                        changes.add(new StoredChange(
                                rows.getObject(1, UUID.class),
                                rows.getString(2),
                                rows.getString(3),
                                rows.getObject(4, UUID.class),
                                rows.getLong(5)));
                    }
                    return changes;
                }
            }
        }
    }

    /**
     * Every row of the patient in each of {@link #UNTOUCHED}, every column as JSON: equal only if nothing changed. The
     * version tables are reached through their record.
     */
    private static Map<String, List<String>> rowsOf(String patient) throws SQLException {
        Map<String, String> queries = new LinkedHashMap<>();
        queries.put("medical_history", "SELECT to_jsonb(r)::text FROM medical_history r WHERE patient_id = ?");
        queries.put(
                "medical_history_version",
                "SELECT to_jsonb(r)::text FROM medical_history_version r WHERE medical_history_id IN"
                        + " (SELECT id FROM medical_history WHERE patient_id = ?)");
        queries.put("allergy", "SELECT to_jsonb(r)::text FROM allergy r WHERE patient_id = ?");
        queries.put(
                "allergy_version",
                "SELECT to_jsonb(r)::text FROM allergy_version r WHERE allergy_id IN"
                        + " (SELECT id FROM allergy WHERE patient_id = ?)");
        queries.put("patient_contact", "SELECT to_jsonb(r)::text FROM patient_contact r WHERE patient_id = ?");
        queries.put("consent_record", "SELECT to_jsonb(r)::text FROM consent_record r WHERE patient_id = ?");
        assertThat(queries.keySet()).containsExactlyElementsOf(UNTOUCHED);
        Map<String, List<String>> rows = new LinkedHashMap<>();
        try (Connection connection = TestPostgresConfiguration.connectAsOwner()) {
            setClinic(connection, CLINIC_A);
            for (Map.Entry<String, String> query : queries.entrySet()) {
                try (PreparedStatement statement = connection.prepareStatement(query.getValue() + " ORDER BY 1")) {
                    statement.setObject(1, UUID.fromString(patient));
                    try (ResultSet found = statement.executeQuery()) {
                        List<String> values = new ArrayList<>();
                        while (found.next()) {
                            values.add(found.getString(1));
                        }
                        rows.put(query.getKey(), values);
                    }
                }
            }
        }
        return rows;
    }

    private static void setClinic(Connection connection, UUID clinic) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, false)")) {
            statement.setString(1, clinic.toString());
            statement.execute();
        }
    }

    private static long deniedListReads(UUID user) throws SQLException {
        return AuditLogDatabase.entries(CLINIC_A, CLINIC_A).stream()
                .filter(entry -> entry.entityType().equals("PATIENT"))
                .filter(entry -> entry.outcome().equals("DENIED"))
                .filter(entry -> user.equals(entry.actorId()))
                .count();
    }

    private <T> T asClinic(UUID clinic, Supplier<T> work) {
        return TenantContext.callAs(clinic, () -> transaction.execute(status -> work.get()));
    }

    private List<String> searchIds(UUID user, String body) {
        MvcTestResult result = search(user, body);
        assertThat(result).hasStatus(HttpStatus.OK);
        return JsonPath.read(body(result), "$.content[*].id");
    }

    private MvcTestResult search(UUID user, String body) {
        return send(mvc.post().uri(PATH + "/search"), user, CLINIC_A, body);
    }

    private MvcTestResult create(UUID user, UUID clinic, String body) {
        return send(mvc.post().uri(PATH), user, clinic, body);
    }

    private MvcTestResult deactivate(UUID user, UUID clinic, String patient, String reason) {
        return send(
                mvc.post().uri(PATH + "/" + patient + "/deactivation"),
                user,
                clinic,
                "{\"reason\":\"" + reason + "\"}");
    }

    private MvcTestResult reactivate(UUID user, UUID clinic, String patient, String reason) {
        return send(
                mvc.post().uri(PATH + "/" + patient + "/reactivation"),
                user,
                clinic,
                "{\"reason\":\"" + reason + "\"}");
    }

    private MvcTestResult get(UUID user, UUID clinic, String path) {
        return mvc.get()
                .uri(path)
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

    @SuppressWarnings("unchecked")
    private Map<String, Object> problem(MvcTestResult result) {
        return json.readValue(result.getResponse().getContentAsByteArray(), Map.class);
    }

    private static String body(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }
}
