package es.crisbr.dentasoft.patients;

import static es.crisbr.dentasoft.SecurityResponses.assertForbidden;
import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import es.crisbr.dentasoft.IntegrationTest;
import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.TestTokens;
import es.crisbr.dentasoft.identity.ClinicRole;
import es.crisbr.dentasoft.identity.IdentityTestDatabase;
import es.crisbr.dentasoft.patients.persistence.PatientContact;
import es.crisbr.dentasoft.patients.persistence.PatientContactRepository;
import es.crisbr.dentasoft.shared.ApiSecurity;
import es.crisbr.dentasoft.tenancy.TenancyTestDatabase;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * The consents of a patient through {@code /api/v1/clinic/patients/{id}/consents} and the legal texts through {@code
 * /api/v1/clinic/consent-texts}, with real tokens and the active clinic checked on every request (M04-T04).
 *
 * <p>Every value is invented.
 */
@IntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ConsentsApiTests {

    private static final String PATIENTS = "/api/v1/clinic/patients";
    private static final String TEXTS = "/api/v1/clinic/consent-texts";
    private static final String PURPOSES = "/api/v1/clinic/consent-purposes";

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d4a1");
    private static final UUID RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d4a2");
    private static final UUID DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d4a3");
    private static final UUID BILLING = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d4a5");
    private static final UUID ADMIN_B = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d4b1");
    private static final List<UUID> USERS = List.of(ADMIN, RECEPTIONIST, DENTIST, BILLING, ADMIN_B);

    /** Invented personal values, unusual enough that they appear somewhere only if something put them there. */
    private static final String GIVEN_NAME = "Nombre inventado Tapir";

    private static final String GUARDIAN_NAME = "Tutor inventado Okapi";

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private PatientContactRepository contacts;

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
        IdentityTestDatabase.insertMembership(CLINIC_A, BILLING, ClinicRole.FACTURACION, true);
        IdentityTestDatabase.insertMembership(CLINIC_B, ADMIN_B, ClinicRole.ADMIN_CLINICA, true);
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of(
                "consent_record",
                "consent_text",
                "consent_purpose_setting",
                "patient_contact",
                "patient_status_change",
                "patient",
                "patient_record_counter",
                "clinic_membership"));
        IdentityTestDatabase.deleteUsers(USERS);
    }

    @Test
    void aGrantAndARevocationAreKeptWithTheirEvidence() {
        String text = publish(ADMIN, CLINIC_A, "APPOINTMENT_REMINDERS");
        String patient = newPatient("1980-01-01");

        MvcTestResult granted = grant(RECEPTIONIST, patient, "APPOINTMENT_REMINDERS", "WHATSAPP", text, null);
        assertThat(granted).hasStatus(HttpStatus.CREATED);
        assertThat(granted).bodyJson().extractingPath("$.action").isEqualTo("GRANTED");
        assertThat(granted).bodyJson().extractingPath("$.consentTextId").isEqualTo(text);
        assertThat(granted).bodyJson().extractingPath("$.recordedBy").isEqualTo(RECEPTIONIST.toString());

        Map<String, Object> current = currentOf(RECEPTIONIST, patient, "APPOINTMENT_REMINDERS", "WHATSAPP");
        assertThat(current).containsEntry("allowed", true);

        assertThat(revoke(BILLING, patient, "APPOINTMENT_REMINDERS", "WHATSAPP"))
                .hasStatus(HttpStatus.CREATED);

        assertThat(currentOf(RECEPTIONIST, patient, "APPOINTMENT_REMINDERS", "WHATSAPP"))
                .containsEntry("allowed", false);
        MvcTestResult history = get(RECEPTIONIST, CLINIC_A, PATIENTS + "/" + patient + "/consents/history");
        assertThat(history).hasStatus(HttpStatus.OK);
        List<String> actions = JsonPath.read(body(history), "$[*].action");
        List<String> recordedBy = JsonPath.read(body(history), "$[*].recordedBy");
        List<String> obtainedVia = JsonPath.read(body(history), "$[*].obtainedVia");
        assertThat(actions).containsExactly("GRANTED", "REVOKED");
        assertThat(recordedBy).containsExactly(RECEPTIONIST.toString(), BILLING.toString());
        assertThat(obtainedVia).containsExactly("IN_PERSON", "PHONE");
    }

    @Test
    void everyPurposeAndChannelIsNoWithoutARecord() {
        String patient = newPatient("1980-01-01");

        MvcTestResult consents = get(BILLING, CLINIC_A, PATIENTS + "/" + patient + "/consents");

        assertThat(consents).hasStatus(HttpStatus.OK);
        List<Boolean> allowed = JsonPath.read(body(consents), "$.consents[*].allowed");
        assertThat(allowed).hasSize(9).containsOnly(false);
    }

    @Test
    void billingNeverGrants() {
        String text = publish(ADMIN, CLINIC_A, "MARKETING");
        String patient = newPatient("1980-01-01");

        assertForbidden(grant(BILLING, patient, "MARKETING", "EMAIL", text, null));
        assertForbidden(get(BILLING, CLINIC_A, TEXTS));
    }

    @Test
    void onlyAnAdministratorPublishesTexts() {
        for (UUID user : List.of(RECEPTIONIST, DENTIST, BILLING)) {
            assertForbidden(send(mvc.post().uri(TEXTS), user, CLINIC_A, textBody("MARKETING", "es", "Texto")));
        }

        String first = publish(ADMIN, CLINIC_A, "MARKETING");
        MvcTestResult second = send(mvc.post().uri(TEXTS), ADMIN, CLINIC_A, textBody("MARKETING", "es", "Texto 2"));

        assertThat(second).hasStatus(HttpStatus.CREATED);
        assertThat(second).bodyJson().extractingPath("$.version").isEqualTo(2);
        MvcTestResult texts = get(DENTIST, CLINIC_A, TEXTS);
        List<String> ids = JsonPath.read(body(texts), "$[*].id");
        assertThat(ids).containsExactly(JsonPath.read(body(second), "$.id"), first);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"purpose\":\"MARKETING\",\"language\":\"ES\",\"body\":\"Texto\"}",
                "{\"purpose\":\"MARKETING\",\"language\":\"esp\",\"body\":\"Texto\"}",
                "{\"purpose\":\"MARKETING\",\"language\":\"es\",\"body\":\"  \"}",
                "{\"language\":\"es\",\"body\":\"Texto\"}"
            })
    void anInvalidTextIsRefused(String body) {
        assertThat(send(mvc.post().uri(TEXTS), ADMIN, CLINIC_A, body)).hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void aGrantNeedsATextOfTheSameClinicAndPurpose() {
        String marketing = publish(ADMIN, CLINIC_A, "MARKETING");
        String otherClinics = publish(ADMIN_B, CLINIC_B, "APPOINTMENT_REMINDERS");
        String patient = newPatient("1980-01-01");

        for (String text : List.of(marketing, otherClinics)) {
            MvcTestResult refused = grant(RECEPTIONIST, patient, "APPOINTMENT_REMINDERS", "EMAIL", text, null);
            assertThat(refused).hasStatus(HttpStatus.BAD_REQUEST);
            assertThat(refused).bodyJson().extractingPath("$.title").isEqualTo("Texto legal no válido");
        }
        List<Object> history =
                JsonPath.read(body(get(RECEPTIONIST, CLINIC_A, PATIENTS + "/" + patient + "/consents/history")), "$");
        assertThat(history).isEmpty();
    }

    @Test
    void withoutADateOfBirthTheResponseAsksForIt() {
        String text = publish(ADMIN, CLINIC_A, "APPOINTMENT_REMINDERS");
        String patient = newPatient(null);

        MvcTestResult refused = grant(RECEPTIONIST, patient, "APPOINTMENT_REMINDERS", "EMAIL", text, null);

        assertThat(refused).hasStatus(HttpStatus.CONFLICT);
        assertThat(refused).bodyJson().extractingPath("$.title").isEqualTo("Falta la fecha de nacimiento");
    }

    @Test
    void aMinorConsentsThroughTheirGuardian() {
        String text = publish(ADMIN, CLINIC_A, "APPOINTMENT_REMINDERS");
        String minor = newPatient(
                LocalDate.now(ZoneId.of("Europe/Madrid")).minusYears(10).toString());
        UUID guardian = TenantContext.callAs(
                CLINIC_A,
                () -> transaction.execute(status -> contacts.save(
                                new PatientContact(UUID.fromString(minor), PatientContactKind.GUARDIAN, GUARDIAN_NAME))
                        .getId()));

        MvcTestResult refused = grant(RECEPTIONIST, minor, "APPOINTMENT_REMINDERS", "EMAIL", text, null);
        assertThat(refused).hasStatus(HttpStatus.CONFLICT);
        assertThat(refused).bodyJson().extractingPath("$.title").isEqualTo("El paciente es menor de 14 años");

        MvcTestResult granted = grant(RECEPTIONIST, minor, "APPOINTMENT_REMINDERS", "EMAIL", text, guardian);
        assertThat(granted).hasStatus(HttpStatus.CREATED);
        assertThat(granted)
                .bodyJson()
                .extractingPath("$.representativeContactId")
                .isEqualTo(guardian.toString());
    }

    @Test
    void anotherClinicsPatientIsNotFound() {
        String patient = newPatient("1980-01-01");

        assertThat(get(ADMIN_B, CLINIC_B, PATIENTS + "/" + patient + "/consents"))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(send(
                        mvc.post().uri(PATIENTS + "/" + patient + "/consents/revocations"),
                        ADMIN_B,
                        CLINIC_B,
                        revocationBody("MARKETING", "EMAIL")))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(get(ADMIN_B, CLINIC_B, TEXTS)).hasStatus(HttpStatus.OK);
    }

    /** Neither the patient's nor the guardian's name reaches the log or a response, whatever happens. */
    @Test
    void personalDataNeverReachesTheLogNorAnError(CapturedOutput output) {
        String text = publish(ADMIN, CLINIC_A, "APPOINTMENT_REMINDERS");
        String minor = newPatient(
                LocalDate.now(ZoneId.of("Europe/Madrid")).minusYears(10).toString());
        UUID relative = TenantContext.callAs(
                CLINIC_A,
                () -> transaction.execute(status -> contacts.save(
                                new PatientContact(UUID.fromString(minor), PatientContactKind.FAMILY, GUARDIAN_NAME))
                        .getId()));

        List<MvcTestResult> errors = List.of(
                grant(RECEPTIONIST, minor, "APPOINTMENT_REMINDERS", "EMAIL", text, null),
                grant(RECEPTIONIST, minor, "APPOINTMENT_REMINDERS", "EMAIL", text, relative),
                grant(BILLING, minor, "APPOINTMENT_REMINDERS", "EMAIL", text, null));
        get(RECEPTIONIST, CLINIC_A, PATIENTS + "/" + minor + "/consents");

        assertThat(errors).allSatisfy(error -> {
            assertThat(error.getResponse().getStatus()).isBetween(400, 499);
            assertThat(body(error)).doesNotContain(GIVEN_NAME, GUARDIAN_NAME);
        });
        assertThat(output.getAll()).doesNotContain(GIVEN_NAME, GUARDIAN_NAME);
    }

    /** ADR 0031: a purpose the clinic stops offering is refused with a stable type, and shown as not offered. */
    @Test
    void aPurposeTheClinicDoesNotOfferIsNotGrantedButStillRevoked() {
        String text = publish(ADMIN, CLINIC_A, "MARKETING");
        String patient = newPatient("1980-01-01");
        assertThat(grant(RECEPTIONIST, patient, "MARKETING", "EMAIL", text, null))
                .hasStatus(HttpStatus.CREATED);

        MvcTestResult chosen = send(mvc.put().uri(PURPOSES), ADMIN, CLINIC_A, purposeBody("MARKETING", false));

        assertThat(chosen).hasStatus(HttpStatus.OK);
        List<Boolean> offered = JsonPath.read(body(chosen), "$[?(@.purpose == 'MARKETING')].offered");
        assertThat(offered).containsExactly(false);
        MvcTestResult refused = grant(RECEPTIONIST, patient, "MARKETING", "SMS", text, null);
        assertThat(refused).hasStatus(HttpStatus.CONFLICT);
        assertThat(refused).bodyJson().extractingPath("$.type").isEqualTo("urn:dentasoft:problem:purpose-not-offered");
        assertThat(currentOf(RECEPTIONIST, patient, "MARKETING", "EMAIL"))
                .containsEntry("allowed", false)
                .containsEntry("offered", false);
        assertThat(currentOf(RECEPTIONIST, patient, "APPOINTMENT_REMINDERS", "EMAIL"))
                .containsEntry("offered", true);
        assertThat(revoke(BILLING, patient, "MARKETING", "EMAIL")).hasStatus(HttpStatus.CREATED);
    }

    @Test
    void onlyAnAdministratorReadsOrChoosesThePurposes() {
        for (UUID user : List.of(RECEPTIONIST, DENTIST, BILLING)) {
            assertForbidden(get(user, CLINIC_A, PURPOSES));
            assertForbidden(send(mvc.put().uri(PURPOSES), user, CLINIC_A, purposeBody("MARKETING", false)));
        }

        MvcTestResult purposes = get(ADMIN, CLINIC_A, PURPOSES);

        assertThat(purposes).hasStatus(HttpStatus.OK);
        List<String> names = JsonPath.read(body(purposes), "$[*].purpose");
        assertThat(names).containsExactly("APPOINTMENT_REMINDERS", "SERVICE_NOTICES", "MARKETING");
    }

    @Test
    void aChoiceNeedsAPurposeAndWhetherItIsOffered() {
        MvcTestResult refused = send(mvc.put().uri(PURPOSES), ADMIN, CLINIC_A, "{\"purpose\":\"MARKETING\"}");

        assertThat(refused).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(refused)
                .bodyJson()
                .extractingPath("$.errors[*].field")
                .asArray()
                .containsExactly("offered");
    }

    // Requests

    /** A new patient of clinic A, admitted by its receptionist; {@code birthDate} may be {@code null}. */
    private String newPatient(String birthDate) {
        String body = "{\"givenName\":\"" + GIVEN_NAME + "\",\"familyName\":\"Prueba\",\"birthDate\":"
                + (birthDate == null ? "null" : "\"" + birthDate + "\"") + "}";
        MvcTestResult created = send(mvc.post().uri(PATIENTS), RECEPTIONIST, CLINIC_A, body);
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return JsonPath.read(body(created), "$.id");
    }

    /** Publishes a text and returns its id. */
    private String publish(UUID admin, UUID clinic, String purpose) {
        MvcTestResult published =
                send(mvc.post().uri(TEXTS), admin, clinic, textBody(purpose, "es", "Texto legal inventado"));
        assertThat(published).hasStatus(HttpStatus.CREATED);
        return JsonPath.read(body(published), "$.id");
    }

    private MvcTestResult grant(
            UUID user, String patient, String purpose, String channel, String text, UUID representative) {
        String body = "{\"purpose\":\"" + purpose + "\",\"channel\":\"" + channel
                + "\",\"obtainedVia\":\"IN_PERSON\",\"consentTextId\":\"" + text + "\",\"representativeContactId\":"
                + (representative == null ? "null" : "\"" + representative + "\"") + "}";
        return send(mvc.post().uri(PATIENTS + "/" + patient + "/consents/grants"), user, CLINIC_A, body);
    }

    private MvcTestResult revoke(UUID user, String patient, String purpose, String channel) {
        return send(
                mvc.post().uri(PATIENTS + "/" + patient + "/consents/revocations"),
                user,
                CLINIC_A,
                revocationBody(purpose, channel));
    }

    private Map<String, Object> currentOf(UUID user, String patient, String purpose, String channel) {
        MvcTestResult consents = get(user, CLINIC_A, PATIENTS + "/" + patient + "/consents");
        assertThat(consents).hasStatus(HttpStatus.OK);
        List<Map<String, Object>> matching = JsonPath.read(
                body(consents), "$.consents[?(@.purpose == '" + purpose + "' && @.channel == '" + channel + "')]");
        assertThat(matching).hasSize(1);
        return matching.getFirst();
    }

    private static String revocationBody(String purpose, String channel) {
        return "{\"purpose\":\"" + purpose + "\",\"channel\":\"" + channel + "\",\"obtainedVia\":\"PHONE\"}";
    }

    private static String purposeBody(String purpose, boolean offered) {
        return "{\"purpose\":\"" + purpose + "\",\"offered\":" + offered + "}";
    }

    private static String textBody(String purpose, String language, String body) {
        return "{\"purpose\":\"" + purpose + "\",\"language\":\"" + language + "\",\"body\":\"" + body + "\"}";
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

    private static String body(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }
}
