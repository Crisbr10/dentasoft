package es.crisbr.dentasoft.patients;

import static es.crisbr.dentasoft.SecurityResponses.assertForbidden;
import static org.assertj.core.api.Assertions.assertThat;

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
import es.crisbr.dentasoft.patients.persistence.Patient;
import es.crisbr.dentasoft.patients.persistence.PatientRepository;
import es.crisbr.dentasoft.patients.persistence.PatientStatusChange;
import es.crisbr.dentasoft.patients.persistence.PatientStatusChangeRepository;
import es.crisbr.dentasoft.shared.ApiSecurity;
import es.crisbr.dentasoft.tenancy.TenancyTestDatabase;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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

/**
 * {@code /api/v1/clinic/patients} with real tokens and the active clinic checked on every request (M04-T02).
 *
 * <ul>
 *   <li>Record numbers are consecutive per clinic, also under concurrent admissions.
 *   <li>Searches ignore case and accents, never treat {@code %} or {@code _} as wildcards, and never leave the clinic.
 *   <li>Duplicates are a warning about the active clinic's patients only.
 *   <li>{@code RECEPCION} never receives clinical data by any route.
 *   <li>Search terms never reach the log.
 * </ul>
 *
 * <p>Every value is invented: the documents are NIEs with small numbers, never a real person's.
 */
@IntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class PatientsApiTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000f4a1");
    private static final UUID RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000f4a2");
    private static final UUID DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000f4a3");
    private static final UUID HYGIENIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000f4a4");
    private static final UUID BILLING = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000f4a5");
    private static final UUID RECEPTIONIST_B = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000f4b1");
    private static final UUID DENTIST_B = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000f4b2");
    /** The dentist who owns clinic A: ADMIN_CLINICA and ODONTOLOGO (M02-T13). */
    private static final UUID OWNER_DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000f4a6");

    private static final List<UUID> USERS =
            List.of(ADMIN, RECEPTIONIST, DENTIST, HYGIENIST, BILLING, RECEPTIONIST_B, DENTIST_B, OWNER_DENTIST);

    private static final String PATH = "/api/v1/clinic/patients";

    /** Invented clinical values, unusual enough that they appear in a response only if something put them there. */
    private static final String CONDITIONS = "Antecedente inventado berilo-3301";

    private static final String SUBSTANCE = "Sustancia inventada jade-4412";

    /** Keys only the clinical view has. */
    private static final List<String> CLINICAL_KEYS =
            List.of("medicalHistory", "allergies", "conditions", "medications", "substance", "severity");

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private PatientRepository patients;

    @Autowired
    private PatientStatusChangeRepository statusChanges;

    @Autowired
    private ClinicalHistoryRecorder recorder;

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
        IdentityTestDatabase.insertMembership(
                CLINIC_A, OWNER_DENTIST, Set.of(ClinicRole.ADMIN_CLINICA, ClinicRole.ODONTOLOGO), true);
        IdentityTestDatabase.insertMembership(CLINIC_B, RECEPTIONIST_B, ClinicRole.RECEPCION, true);
        IdentityTestDatabase.insertMembership(CLINIC_B, DENTIST_B, ClinicRole.ODONTOLOGO, true);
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
                "clinic_membership"));
        IdentityTestDatabase.deleteUsers(USERS);
    }

    // Admission and record numbers

    @Test
    void anAdmissionGetsTheClinicsNextRecordNumber() {
        MvcTestResult first = create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba Uno", null));
        MvcTestResult second = create(DENTIST, CLINIC_A, patient("Luis", "Prueba Dos", null));

        assertThat(first).hasStatus(HttpStatus.CREATED);
        assertThat(first).bodyJson().extractingPath("$.recordNumber").isEqualTo(1);
        assertThat(first).bodyJson().extractingPath("$.version").isEqualTo(0);
        String id = JsonPath.read(body(first), "$.id");
        assertThat(first.getResponse().getHeader(HttpHeaders.LOCATION)).isEqualTo(PATH + "/" + id);
        assertThat(second).bodyJson().extractingPath("$.recordNumber").isEqualTo(2);
    }

    /** Each clinic numbers its own patients: clinic B's first patient is number 1 too. */
    @Test
    void eachClinicHasItsOwnNumbering() {
        create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba Uno", null));
        create(RECEPTIONIST, CLINIC_A, patient("Luis", "Prueba Dos", null));

        assertThat(create(RECEPTIONIST_B, CLINIC_B, patient("Eva", "Prueba Tres", null)))
                .bodyJson()
                .extractingPath("$.recordNumber")
                .isEqualTo(1);
    }

    /** Twenty admissions at once in the same clinic: twenty different numbers, from 1 to 20, with no gap. */
    @Test
    void concurrentAdmissionsNeverShareARecordNumber() throws Exception {
        int admissions = 20;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcTestResult>> results = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(admissions)) {
            for (int i = 0; i < admissions; i++) {
                String body = patient("Paciente", "Concurrente " + (char) ('A' + i), null);
                results.add(executor.submit(() -> {
                    start.await();
                    return create(RECEPTIONIST, CLINIC_A, body);
                }));
            }
            start.countDown();
            List<Integer> numbers = new ArrayList<>();
            for (Future<MvcTestResult> result : results) {
                MvcTestResult created = result.get();
                assertThat(created).hasStatus(HttpStatus.CREATED);
                numbers.add(JsonPath.read(body(created), "$.recordNumber"));
            }
            assertThat(numbers)
                    .containsExactlyInAnyOrderElementsOf(java.util.stream.IntStream.rangeClosed(1, admissions)
                            .boxed()
                            .toList());
        }
    }

    @Test
    void textIsStrippedAndTheDocumentNormalized() {
        MvcTestResult created = create(
                RECEPTIONIST,
                CLINIC_A,
                "{\"givenName\":\"  Ana \",\"familyName\":\" Prueba \",\"nationalId\":\" " + spaced(nie(7))
                        + " \",\"email\":\"  \",\"sex\":\"FEMALE\"}");

        assertThat(created).hasStatus(HttpStatus.CREATED);
        assertThat(created).bodyJson().extractingPath("$.givenName").isEqualTo("Ana");
        assertThat(created).bodyJson().extractingPath("$.familyName").isEqualTo("Prueba");
        assertThat(created).bodyJson().extractingPath("$.nationalId").isEqualTo(nie(7));
        assertThat(created).bodyJson().extractingPath("$.email").isNull();
        assertThat(created).bodyJson().extractingPath("$.sex").isEqualTo("FEMALE");
    }

    @Test
    void theSexIsUnknownWhenMissing() {
        assertThat(create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", null)))
                .bodyJson()
                .extractingPath("$.sex")
                .isEqualTo("UNKNOWN");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // The document: a DNI or NIE with its check letter; never a CIF.
                "\"nationalId\":\"X0000007A\"",
                "\"nationalId\":\"00000023Z\"",
                "\"nationalId\":\"B12345674\"",
                "\"nationalId\":\"PASAPORTE1\"",
                // The telephone.
                "\"phone\":\"612 34\"",
                "\"phone\":\"teléfono 612345678\"",
                "\"phone\":\"++34612345678\"",
                "\"phone\":\"612345678901234567890\"",
                // The email.
                "\"email\":\"ana@localhost\"",
                "\"email\":\"no es un email\"",
                // The date of birth: never in the future, never before 1900.
                "\"birthDate\":\"2999-01-01\"",
                "\"birthDate\":\"1899-12-31\"",
                // Country and language codes.
                "\"countryCode\":\"es\"",
                "\"preferredLanguage\":\"ES\"",
                // Closed lists take only the exact name.
                "\"sex\":\"1\"",
                "\"sex\":\"female\""
            })
    void invalidPatientsAreRefused(String field) {
        MvcTestResult refused =
                create(RECEPTIONIST, CLINIC_A, "{\"givenName\":\"Ana\",\"familyName\":\"Prueba\"," + field + "}");

        assertThat(refused).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(search(RECEPTIONIST, CLINIC_A, "{}"))
                .bodyJson()
                .extractingPath("$.page.totalElements")
                .isEqualTo(0);
    }

    /**
     * "Today" is the clinic's: in a clinic 14 hours ahead of UTC and in one 11 hours behind, today's date is accepted
     * and tomorrow's refused, whatever the time in UTC.
     */
    @ParameterizedTest
    @ValueSource(strings = {"Pacific/Kiritimati", "Pacific/Pago_Pago", "Europe/Madrid"})
    void aBirthDateAfterTheClinicsTodayIsRefused(String timeZone) throws SQLException {
        setTimeZone(CLINIC_A, timeZone);
        LocalDate today = LocalDate.now(ZoneId.of(timeZone));

        assertThat(create(RECEPTIONIST, CLINIC_A, birthDate(today.plusDays(1)))).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(create(RECEPTIONIST, CLINIC_A, birthDate(today))).hasStatus(HttpStatus.CREATED);
        assertThat(duplicates(
                        RECEPTIONIST,
                        CLINIC_A,
                        "{\"givenName\":\"Ana\",\"familyName\":\"Prueba\"," + "\"birthDate\":\"" + today.plusDays(1)
                                + "\"}"))
                .hasStatus(HttpStatus.BAD_REQUEST);
    }

    /** The errors name the field, never the value sent. */
    @Test
    void validationErrorsNeverRepeatTheValueSent() {
        MvcTestResult refused = create(
                RECEPTIONIST,
                CLINIC_A,
                "{\"givenName\":\"Ana\",\"familyName\":\"Prueba\",\"nationalId\":\"X0000007A\","
                        + "\"phone\":\"612 34\",\"email\":\"ana@localhost\"}");

        assertThat(refused).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(body(refused)).contains("nationalId", "phone", "email");
        assertThat(body(refused)).doesNotContain("X0000007A", "612 34", "ana@localhost");
    }

    // Changes

    @Test
    void aChangeKeepsTheRecordNumberAndChecksTheVersion() {
        String id = idOf(create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", null)));

        MvcTestResult changed = update(RECEPTIONIST, CLINIC_A, id, patientWithVersion("Ana María", "Prueba", null, 0));
        MvcTestResult stale = update(RECEPTIONIST, CLINIC_A, id, patientWithVersion("Ana", "Prueba", null, 0));

        assertThat(changed).hasStatus(HttpStatus.OK);
        assertThat(changed).bodyJson().extractingPath("$.givenName").isEqualTo("Ana María");
        assertThat(changed).bodyJson().extractingPath("$.recordNumber").isEqualTo(1);
        assertThat(changed).bodyJson().extractingPath("$.version").isEqualTo(1);
        assertThat(stale).hasStatus(HttpStatus.CONFLICT);
    }

    /** A new document gets a new blind index: the patient is found by it, and no longer by the old one. */
    @Test
    void aChangedDocumentIsSearchedByTheNewOneOnly() {
        String id = idOf(create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", nie(1))));

        assertThat(update(RECEPTIONIST, CLINIC_A, id, patientWithVersion("Ana", "Prueba", nie(2), 0)))
                .hasStatus(HttpStatus.OK);

        assertThat(searchIds(RECEPTIONIST, CLINIC_A, "{\"nationalId\":\"" + nie(2) + "\"}"))
                .containsExactly(id);
        assertThat(searchIds(RECEPTIONIST, CLINIC_A, "{\"nationalId\":\"" + nie(1) + "\"}"))
                .isEmpty();
    }

    // Search

    @Test
    void namesAreSearchedWithoutCaseOrAccents() {
        String maria = idOf(create(RECEPTIONIST, CLINIC_A, patient("María", "Núñez Prueba", null)));
        idOf(create(RECEPTIONIST, CLINIC_A, patient("Mario", "Pruebas", null)));

        assertThat(searchIds(RECEPTIONIST, CLINIC_A, name("MARIA nunez"))).containsExactly(maria);
        assertThat(searchIds(RECEPTIONIST, CLINIC_A, name("núñez"))).containsExactly(maria);
        assertThat(searchIds(RECEPTIONIST, CLINIC_A, name("prueba mar"))).hasSize(2);
        assertThat(searchIds(RECEPTIONIST, CLINIC_A, name("garcía"))).isEmpty();
    }

    /** A {@code %}, {@code _} or {@code \} is looked for as such: none of them lists every patient. */
    @ParameterizedTest
    @ValueSource(strings = {"%", "_", "\\\\", "%%", "a%", "_n_"})
    void wildcardsInANameAreNotWildcards(String term) {
        create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", null));
        create(RECEPTIONIST, CLINIC_A, patient("Luis", "Prueba", null));

        assertThat(searchIds(RECEPTIONIST, CLINIC_A, name(term))).isEmpty();
    }

    /** The escaped characters are still found as themselves: a literal {@code _} matches only an {@code _}. */
    @Test
    void wildcardCharactersInNamesAreFoundLiterally() throws SQLException {
        String underscore = idOf(create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", null)));
        String percent = idOf(create(RECEPTIONIST, CLINIC_A, patient("Luis", "Prueba", null)));
        String backslash = idOf(create(RECEPTIONIST, CLINIC_A, patient("Eva", "Prueba", null)));
        String plain = idOf(create(RECEPTIONIST, CLINIC_A, patient("Axm", "Prueba", null)));
        // Names cannot hold these characters through the API: they are written as the owner, as an import could.
        setNameSearch(underscore, "a_m prueba");
        setNameSearch(percent, "a%m prueba");
        setNameSearch(backslash, "a\\m prueba");
        setNameSearch(plain, "axm prueba");

        assertThat(searchIds(RECEPTIONIST, CLINIC_A, name("a_m"))).containsExactly(underscore);
        assertThat(searchIds(RECEPTIONIST, CLINIC_A, name("a%m"))).containsExactly(percent);
        assertThat(searchIds(RECEPTIONIST, CLINIC_A, name("a\\\\m"))).containsExactly(backslash);
    }

    @Test
    void telephonesAreSearchedNormalized() {
        String id = idOf(create(
                RECEPTIONIST,
                CLINIC_A,
                "{\"givenName\":\"Ana\",\"familyName\":\"Prueba\",\"phone\":\"+34 699 000 001\"}"));

        assertThat(searchIds(RECEPTIONIST, CLINIC_A, "{\"phone\":\"699000001\"}"))
                .containsExactly(id);
        assertThat(searchIds(RECEPTIONIST, CLINIC_A, "{\"phone\":\"0034 699-00-00-01\"}"))
                .containsExactly(id);
        assertThat(searchIds(RECEPTIONIST, CLINIC_A, "{\"phone\":\"699 000 002\"}"))
                .isEmpty();
    }

    @Test
    void recordNumbersAndDocumentsAreSearchedExactly() {
        String first = idOf(create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", nie(1))));
        String second = idOf(create(RECEPTIONIST, CLINIC_A, patient("Luis", "Prueba", nie(11))));

        assertThat(searchIds(RECEPTIONIST, CLINIC_A, "{\"recordNumber\":2}")).containsExactly(second);
        assertThat(searchIds(
                        RECEPTIONIST,
                        CLINIC_A,
                        "{\"nationalId\":\"" + spaced(nie(1)).toLowerCase() + "\"}"))
                .containsExactly(first);
        // An equality on the whole document: no prefix or partial match.
        assertThat(searchIds(RECEPTIONIST, CLINIC_A, "{\"nationalId\":\"" + nie(111) + "\"}"))
                .isEmpty();
    }

    @Test
    void criteriaAreCombined() {
        create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", nie(1)));
        String luis = idOf(create(RECEPTIONIST, CLINIC_A, patient("Luis", "Prueba", nie(2))));

        assertThat(searchIds(RECEPTIONIST, CLINIC_A, "{\"name\":\"prueba\",\"nationalId\":\"" + nie(2) + "\"}"))
                .containsExactly(luis);
    }

    @Test
    void softDeletedPatientsAreLeftOut() {
        String ana = idOf(create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", nie(1))));
        String luis = idOf(create(RECEPTIONIST, CLINIC_A, patient("Luis", "Prueba", null)));
        asClinic(CLINIC_A, () -> {
            Patient patient = patients.findById(UUID.fromString(ana)).orElseThrow();
            patient.deactivate(Instant.now());
            statusChanges.save(PatientStatusChange.deactivation(
                    patient.getId(), PatientDeactivationReason.DUPLICATE, patient.getVersion() + 1));
            return patients.save(patient);
        });

        assertThat(searchIds(RECEPTIONIST, CLINIC_A, name("prueba"))).containsExactly(luis);
        assertThat(duplicates(RECEPTIONIST, CLINIC_A, duplicateQuery("Otra", "Persona", null, nie(1))))
                .bodyJson()
                .extractingPath("$")
                .asArray()
                .isEmpty();
    }

    @Test
    void pagesHaveAtMostAHundredPatients() {
        create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", null));

        MvcTestResult page = mvc.post()
                .uri(PATH + "/search?size=500")
                .header(
                        HttpHeaders.AUTHORIZATION,
                        TestTokens.token(RECEPTIONIST).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")
                .exchange();

        assertThat(page).hasStatus(HttpStatus.OK);
        assertThat(page).bodyJson().extractingPath("$.page.size").isEqualTo(100);
    }

    @Test
    void anUnknownSortIsRefused() {
        MvcTestResult refused = mvc.post()
                .uri(PATH + "/search?sort=nameSearch")
                .header(
                        HttpHeaders.AUTHORIZATION,
                        TestTokens.token(RECEPTIONIST).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")
                .exchange();

        assertThat(refused).hasStatus(HttpStatus.BAD_REQUEST);
    }

    // Duplicates

    @Test
    void duplicatesAreFoundByDocumentOrByNamesAndBirthDate() {
        String byDocument = idOf(create(RECEPTIONIST, CLINIC_A, patient("Eva", "Otra", nie(3))));
        String byName = idOf(create(
                RECEPTIONIST,
                CLINIC_A,
                "{\"givenName\":\"María\",\"familyName\":\"Núñez\",\"birthDate\":\"1990-05-01\"}"));
        create(
                RECEPTIONIST,
                CLINIC_A,
                "{\"givenName\":\"María\",\"familyName\":\"Núñez\",\"birthDate\":\"1990-05-02\"}");

        MvcTestResult found =
                duplicates(RECEPTIONIST, CLINIC_A, duplicateQuery("maria", "NUNEZ", "1990-05-01", nie(3)));

        assertThat(found).hasStatus(HttpStatus.OK);
        assertThat(found).bodyJson().extractingPath("$[*].id").asArray().containsExactly(byDocument, byName);
        assertThat(found).bodyJson().extractingPath("$[0].reasons").asArray().containsExactly("NATIONAL_ID");
        assertThat(found).bodyJson().extractingPath("$[1].reasons").asArray().containsExactly("NAME_AND_BIRTH_DATE");
        for (String key : List.of("nationalId", "phone", "email", "addressLine")) {
            assertThat(body(found)).doesNotContain("\"" + key + "\"");
        }
    }

    /** A possible duplicate is a warning: the client may still admit the patient. */
    @Test
    void aDuplicateNeverBlocksAnAdmission() {
        create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", nie(4)));

        MvcTestResult second = create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", nie(4)));

        assertThat(second).hasStatus(HttpStatus.CREATED);
        assertThat(second).bodyJson().extractingPath("$.recordNumber").isEqualTo(2);
    }

    // Isolation between clinics

    @Test
    void anotherClinicsPatientIsNotFoundByAnyRoute() {
        String id = idOf(create(
                RECEPTIONIST,
                CLINIC_A,
                "{\"givenName\":\"Ana\",\"familyName\":\"Prueba\",\"nationalId\":\"" + nie(5)
                        + "\",\"phone\":\"699000005\",\"birthDate\":\"1990-01-01\"}"));
        storeClinicalData(CLINIC_A, id);

        assertThat(get(RECEPTIONIST_B, CLINIC_B, PATH + "/" + id)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(get(DENTIST_B, CLINIC_B, PATH + "/" + id + "/clinical")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(update(RECEPTIONIST_B, CLINIC_B, id, patientWithVersion("Cambio", "Ajeno", null, 0)))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(searchIds(RECEPTIONIST_B, CLINIC_B, "{}")).isEmpty();
        assertThat(searchIds(RECEPTIONIST_B, CLINIC_B, name("ana prueba"))).isEmpty();
        assertThat(searchIds(RECEPTIONIST_B, CLINIC_B, "{\"phone\":\"699000005\"}"))
                .isEmpty();
        assertThat(searchIds(RECEPTIONIST_B, CLINIC_B, "{\"recordNumber\":1}")).isEmpty();
        assertThat(searchIds(RECEPTIONIST_B, CLINIC_B, "{\"nationalId\":\"" + nie(5) + "\"}"))
                .isEmpty();
        assertThat(duplicates(RECEPTIONIST_B, CLINIC_B, duplicateQuery("Ana", "Prueba", "1990-01-01", nie(5))))
                .bodyJson()
                .extractingPath("$")
                .asArray()
                .isEmpty();
        // Nothing of clinic A changed.
        assertThat(get(RECEPTIONIST, CLINIC_A, PATH + "/" + id))
                .bodyJson()
                .extractingPath("$.givenName")
                .isEqualTo("Ana");
    }

    /** The same document in two clinics is two unrelated patients: neither clinic is warned about the other's. */
    @Test
    void theSameDocumentInAnotherClinicIsNoDuplicate() {
        create(RECEPTIONIST_B, CLINIC_B, patient("Ana", "Prueba", nie(6)));

        assertThat(duplicates(RECEPTIONIST, CLINIC_A, duplicateQuery("Ana", "Prueba", null, nie(6))))
                .bodyJson()
                .extractingPath("$")
                .asArray()
                .isEmpty();
        assertThat(create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", nie(6))))
                .bodyJson()
                .extractingPath("$.recordNumber")
                .isEqualTo(1);
    }

    // Roles

    @Test
    void clinicalRolesReadTheClinicalData() {
        String id = idOf(create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", null)));
        storeClinicalData(CLINIC_A, id);

        for (UUID user : List.of(DENTIST, HYGIENIST)) {
            MvcTestResult clinical = get(user, CLINIC_A, PATH + "/" + id + "/clinical");

            assertThat(clinical).hasStatus(HttpStatus.OK);
            assertThat(clinical).bodyJson().extractingPath("$.patientId").isEqualTo(id);
            assertThat(clinical)
                    .bodyJson()
                    .extractingPath("$.medicalHistory.conditions")
                    .isEqualTo(CONDITIONS);
            assertThat(clinical)
                    .bodyJson()
                    .extractingPath("$.allergies[0].substance")
                    .isEqualTo(SUBSTANCE);
            assertThat(clinical)
                    .bodyJson()
                    .extractingPath("$.allergies[0].severity")
                    .isEqualTo("SEVERE");
        }
    }

    /** {@code RECEPCION} gets no clinical data by any route: neither the keys nor the values. */
    @Test
    void aReceptionistNeverReceivesClinicalData() {
        String id = idOf(create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", nie(8))));
        storeClinicalData(CLINIC_A, id);

        List<MvcTestResult> responses = List.of(
                create(RECEPTIONIST, CLINIC_A, patient("Luis", "Prueba", null)),
                update(RECEPTIONIST, CLINIC_A, id, patientWithVersion("Ana", "Prueba", nie(8), 0)),
                get(RECEPTIONIST, CLINIC_A, PATH + "/" + id),
                search(RECEPTIONIST, CLINIC_A, "{}"),
                search(RECEPTIONIST, CLINIC_A, name("ana")),
                duplicates(RECEPTIONIST, CLINIC_A, duplicateQuery("Ana", "Prueba", null, nie(8))));
        for (MvcTestResult response : responses) {
            assertThat(response.getResponse().getStatus()).isLessThan(300);
            String json = body(response);
            for (String key : CLINICAL_KEYS) {
                assertThat(json).doesNotContain("\"" + key + "\"");
            }
            assertThat(json).doesNotContain(CONDITIONS, SUBSTANCE);
        }

        MvcTestResult clinical = get(RECEPTIONIST, CLINIC_A, PATH + "/" + id + "/clinical");
        assertForbidden(clinical);
        assertThat(body(clinical)).doesNotContain(CONDITIONS, SUBSTANCE);
    }

    /**
     * The clinic's administrator who is also its dentist reads clinical data through {@code ODONTOLOGO} (M02-T13),
     * only in their own clinic.
     */
    @Test
    void anAdministratorWhoIsAlsoADentistReadsTheClinicalData() {
        String id = idOf(create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", null)));
        storeClinicalData(CLINIC_A, id);
        String idInB = idOf(create(RECEPTIONIST_B, CLINIC_B, patient("Luis", "Prueba", null)));

        MvcTestResult clinical = get(OWNER_DENTIST, CLINIC_A, PATH + "/" + id + "/clinical");

        assertThat(clinical).hasStatus(HttpStatus.OK);
        assertThat(clinical)
                .bodyJson()
                .extractingPath("$.allergies[0].substance")
                .isEqualTo(SUBSTANCE);
        assertForbidden(get(OWNER_DENTIST, CLINIC_B, PATH + "/" + idInB + "/clinical"));
        assertThat(get(OWNER_DENTIST, CLINIC_A, PATH + "/" + idInB + "/clinical"))
                .hasStatus(HttpStatus.NOT_FOUND);
    }

    /** Only the clinical roles read clinical data: an administrator who is only an administrator does not. */
    @Test
    void administratorsAndBillingDoNotReadClinicalData() {
        String id = idOf(create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", null)));
        storeClinicalData(CLINIC_A, id);

        for (UUID user : List.of(ADMIN, BILLING)) {
            MvcTestResult clinical = get(user, CLINIC_A, PATH + "/" + id + "/clinical");
            assertForbidden(clinical);
            assertThat(body(clinical)).doesNotContain(CONDITIONS, SUBSTANCE);
        }
    }

    @Test
    void billingReadsAndSearchesButNeverWrites() {
        String id = idOf(create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", null)));

        assertThat(get(BILLING, CLINIC_A, PATH + "/" + id)).hasStatus(HttpStatus.OK);
        assertThat(searchIds(BILLING, CLINIC_A, "{}")).containsExactly(id);
        assertForbidden(create(BILLING, CLINIC_A, patient("Luis", "Prueba", null)));
        assertForbidden(update(BILLING, CLINIC_A, id, patientWithVersion("Cambio", "Prueba", null, 0)));
        assertForbidden(duplicates(BILLING, CLINIC_A, duplicateQuery("Ana", "Prueba", null, null)));
        assertThat(searchIds(ADMIN, CLINIC_A, "{}")).containsExactly(id);
    }

    // Audit

    @Test
    void readsAreAudited() throws SQLException {
        String id = idOf(create(RECEPTIONIST, CLINIC_A, patient("Ana", "Prueba", null)));
        UUID patient = UUID.fromString(id);
        // The clinic's entries outlive each test, as the log cannot be deleted: only the new ones count.
        long listReadsBefore = listReads();

        get(RECEPTIONIST, CLINIC_A, PATH + "/" + id);
        get(DENTIST, CLINIC_A, PATH + "/" + id + "/clinical");
        get(RECEPTIONIST, CLINIC_A, PATH + "/" + id + "/clinical");
        search(RECEPTIONIST, CLINIC_A, name("ana"));
        duplicates(RECEPTIONIST, CLINIC_A, duplicateQuery("Ana", "Prueba", null, null));

        List<StoredEntry> entries = AuditLogDatabase.entries(CLINIC_A, patient);
        assertThat(entries)
                .extracting(StoredEntry::action, StoredEntry::entityType, StoredEntry::outcome, StoredEntry::actorId)
                .contains(
                        org.assertj.core.groups.Tuple.tuple("READ", "PATIENT", "SUCCESS", RECEPTIONIST),
                        org.assertj.core.groups.Tuple.tuple("READ", "PATIENT_CLINICAL", "SUCCESS", DENTIST),
                        org.assertj.core.groups.Tuple.tuple("READ", "PATIENT_CLINICAL", "DENIED", RECEPTIONIST));
        // A list read is one entry about the clinic, without the terms searched.
        assertThat(listReads() - listReadsBefore).isEqualTo(2);
        List<StoredEntry> lists = patientListReads();
        assertThat(lists).allSatisfy(entry -> {
            assertThat(entry.action()).isEqualTo("READ");
            assertThat(String.valueOf(entry.details())).doesNotContain("ana", "Prueba");
        });
    }

    private static List<StoredEntry> patientListReads() throws SQLException {
        return AuditLogDatabase.entries(CLINIC_A, CLINIC_A).stream()
                .filter(entry -> entry.entityType().equals("PATIENT"))
                .toList();
    }

    private static long listReads() throws SQLException {
        return patientListReads().size();
    }

    // Logs

    /** Searches, their errors and failed admissions never put a name, a telephone or a document in the log. */
    @Test
    void searchTermsNeverReachTheLog(CapturedOutput output) {
        String name = "Zenobia Quintanilla";
        String phone = "699 123 457";
        String document = nie(9);
        create(
                RECEPTIONIST,
                CLINIC_A,
                "{\"givenName\":\"Zenobia\",\"familyName\":\"Quintanilla\",\"phone\":\"" + phone
                        + "\",\"nationalId\":\"" + document + "\"}");

        search(
                RECEPTIONIST,
                CLINIC_A,
                "{\"name\":\"" + name + "\",\"phone\":\"" + phone + "\",\"nationalId\":\"" + document + "\"}");
        search(
                RECEPTIONIST,
                CLINIC_A,
                "{\"name\":\"" + name + "\",\"phone\":\"" + phone + "\",\"nationalId\":\"" + "X0000009A\"}");
        search(RECEPTIONIST, CLINIC_A, "{\"name\":\"" + name + "\",\"phone\":");
        search(RECEPTIONIST_B, CLINIC_A, "{\"name\":\"" + name + "\"}");
        duplicates(RECEPTIONIST, CLINIC_A, duplicateQuery("Zenobia", "Quintanilla", null, document));

        assertThat(output.getAll())
                .doesNotContain("Zenobia", "Quintanilla", "zenobia", "699 123 457", "699123457", document, "X0000009A");
    }

    // Helpers

    /** An invented NIE with its check letter: X, then {@code n} in seven digits. */
    static String nie(int n) {
        return "X%07d%c".formatted(n, "TRWAGMYFPDXBNJZSQVHLCKE".charAt(n % 23));
    }

    /** {@code document} the way people type it: with a space and a hyphen. */
    private static String spaced(String document) {
        return document.charAt(0) + " " + document.substring(1, 8) + "-" + document.charAt(8);
    }

    private static String birthDate(LocalDate date) {
        return "{\"givenName\":\"Ana\",\"familyName\":\"Prueba\",\"birthDate\":\"" + date + "\"}";
    }

    /** Changes the time zone of {@code clinic} as the owner. */
    private static void setTimeZone(UUID clinic, String timeZone) throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner()) {
            try (PreparedStatement statement =
                    connection.prepareStatement("SELECT set_config('app.tenant_id', ?, false)")) {
                statement.setString(1, clinic.toString());
                statement.execute();
            }
            try (PreparedStatement statement =
                    connection.prepareStatement("UPDATE clinic SET timezone = ? WHERE id = ?")) {
                statement.setString(1, timeZone);
                statement.setObject(2, clinic);
                assertThat(statement.executeUpdate()).isEqualTo(1);
            }
        }
    }

    private static void setNameSearch(String patient, String nameSearch) throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner()) {
            try (PreparedStatement statement =
                    connection.prepareStatement("SELECT set_config('app.tenant_id', ?, false)")) {
                statement.setString(1, CLINIC_A.toString());
                statement.execute();
            }
            try (PreparedStatement statement =
                    connection.prepareStatement("UPDATE patient SET name_search = ? WHERE id = ?")) {
                statement.setString(1, nameSearch);
                statement.setObject(2, UUID.fromString(patient));
                assertThat(statement.executeUpdate()).isEqualTo(1);
            }
        }
    }

    private static String patient(String givenName, String familyName, String nationalId) {
        return "{\"givenName\":\"" + givenName + "\",\"familyName\":\"" + familyName + "\""
                + (nationalId == null ? "" : ",\"nationalId\":\"" + nationalId + "\"") + "}";
    }

    private static String patientWithVersion(String givenName, String familyName, String nationalId, long version) {
        String patient = patient(givenName, familyName, nationalId);
        return patient.substring(0, patient.length() - 1) + ",\"version\":" + version + "}";
    }

    private static String name(String term) {
        return "{\"name\":\"" + term + "\"}";
    }

    private static String duplicateQuery(String givenName, String familyName, String birthDate, String nationalId) {
        return "{\"givenName\":\"" + givenName + "\",\"familyName\":\"" + familyName + "\""
                + (birthDate == null ? "" : ",\"birthDate\":\"" + birthDate + "\"")
                + (nationalId == null ? "" : ",\"nationalId\":\"" + nationalId + "\"") + "}";
    }

    private void storeClinicalData(UUID clinic, String patientId) {
        asClinic(clinic, () -> {
            UUID patient = UUID.fromString(patientId);
            MedicalHistory history = new MedicalHistory(patient);
            history.setConditions(CONDITIONS);
            recorder.record(history, ClinicalChange.CREATED);
            return recorder.record(
                    new Allergy(patient, SUBSTANCE, AllergySeverity.SEVERE), ClinicalChange.CREATED, null);
        });
    }

    private <T> T asClinic(UUID clinic, java.util.function.Supplier<T> work) {
        return TenantContext.callAs(clinic, () -> transaction.execute(status -> work.get()));
    }

    private List<String> searchIds(UUID user, UUID clinic, String body) {
        MvcTestResult result = search(user, clinic, body);
        assertThat(result).hasStatus(HttpStatus.OK);
        return JsonPath.read(body(result), "$.content[*].id");
    }

    private MvcTestResult create(UUID user, UUID clinic, String body) {
        return send(mvc.post().uri(PATH), user, clinic, body);
    }

    private MvcTestResult update(UUID user, UUID clinic, String id, String body) {
        return send(mvc.put().uri(PATH + "/" + id), user, clinic, body);
    }

    private MvcTestResult search(UUID user, UUID clinic, String body) {
        return send(mvc.post().uri(PATH + "/search"), user, clinic, body);
    }

    private MvcTestResult duplicates(UUID user, UUID clinic, String body) {
        return send(mvc.post().uri(PATH + "/duplicates"), user, clinic, body);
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

    private static String body(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }
}
