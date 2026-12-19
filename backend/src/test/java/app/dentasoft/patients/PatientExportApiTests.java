package app.dentasoft.patients;

import static app.dentasoft.SecurityResponses.assertForbidden;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestData;
import app.dentasoft.TestPostgresConfiguration;
import app.dentasoft.TestTokens;
import app.dentasoft.audit.AuditLogDatabase;
import app.dentasoft.audit.AuditLogDatabase.StoredEntry;
import app.dentasoft.identity.ClinicRole;
import app.dentasoft.identity.IdentityTestDatabase;
import app.dentasoft.patients.persistence.PatientContact;
import app.dentasoft.patients.persistence.PatientContactRepository;
import app.dentasoft.shared.ApiSecurity;
import app.dentasoft.tenancy.TenancyTestDatabase;
import app.dentasoft.tenancy.TenantContext;
import app.dentasoft.tenancy.persistence.ClinicSettings;
import app.dentasoft.tenancy.persistence.ClinicSettingsRepository;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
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
import tools.jackson.databind.json.JsonMapper;

/**
 * A patient's data export for the right of access through {@code GET /api/v1/clinic/patients/{id}/export}, with real
 * tokens and the active clinic checked on every request (M04-T05, ADR 0029).
 *
 * <ul>
 *   <li>Only a user with {@code ADMIN_CLINICA} and also {@code ODONTOLOGO} or {@code HIGIENISTA}; every denial is
 *       audited.
 *   <li>A JSON attachment named by the record number, never cached, with every section and the full history, for
 *       deactivated patients too.
 *   <li>One {@code PATIENT_EXPORT} audit entry and nothing else stored; nothing crosses clinics; no exported value
 *       reaches the log.
 * </ul>
 *
 * <p>Every value is invented: the document is a NIE with a small number, never a real person's.
 */
@IntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class PatientExportApiTests {

    private static final String PATH = "/api/v1/clinic/patients";
    private static final String TEXTS = "/api/v1/clinic/consent-texts";

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000e5a1");
    private static final UUID RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000e5a2");
    private static final UUID DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000e5a3");
    private static final UUID HYGIENIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000e5a4");
    private static final UUID BILLING = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000e5a5");
    /** ADMIN_CLINICA and ODONTOLOGO: the dentist who owns the clinic. */
    private static final UUID OWNER_DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000e5a6");
    /** ADMIN_CLINICA and HIGIENISTA. */
    private static final UUID OWNER_HYGIENIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000e5a7");
    /** ADMIN_CLINICA and ODONTOLOGO of clinic B. */
    private static final UUID OWNER_DENTIST_B = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000e5b1");

    private static final List<UUID> USERS =
            List.of(ADMIN, RECEPTIONIST, DENTIST, HYGIENIST, BILLING, OWNER_DENTIST, OWNER_HYGIENIST, OWNER_DENTIST_B);

    private static final Map<String, UUID> BY_ROLE = Map.of(
            "ADMIN_CLINICA", ADMIN,
            "RECEPCION", RECEPTIONIST,
            "ODONTOLOGO", DENTIST,
            "HIGIENISTA", HYGIENIST,
            "FACTURACION", BILLING,
            "ADMIN_CLINICA+ODONTOLOGO", OWNER_DENTIST,
            "ADMIN_CLINICA+HIGIENISTA", OWNER_HYGIENIST);

    /** The tables with the clinic's patient data, and the consent texts: an export adds no row to any of them. */
    private static final List<String> DATA_TABLES = List.of(
            "patient",
            "patient_contact",
            "medical_history",
            "medical_history_version",
            "allergy",
            "allergy_version",
            "consent_text",
            "consent_record",
            "patient_status_change",
            "patient_record_counter",
            "clinic_settings");

    /** Invented values, unusual enough that they appear somewhere only if something put them there. */
    private static final String GIVEN_NAME = "Eulalia";

    private static final String FAMILY_NAME = "Exportada Inventada";
    private static final String NATIONAL_ID = PatientsApiTests.nie(41);
    private static final String PHONE = "612000041";
    private static final String EMAIL = "eulalia.exportada@ejemplo.test";
    private static final String ADDRESS = "Calle Inventada Quokka 41";
    private static final String CITY = "Villainventada";
    private static final String PROVINCE = "Provincia Inventada Kiwi";
    private static final String CONTACT_NAME = "Tutor Inventado Dingo";
    private static final String WITHDRAWN_CONTACT_NAME = "Familiar Inventado Wombat";
    private static final String FIRST_CONDITIONS = "Antecedente inventado Narval-41 primero";
    private static final String CONDITIONS = "Antecedente inventado Narval-41";
    private static final String MEDICATIONS = "Medicacion inventada Lemur-41";
    private static final String HISTORY_NOTES = "Nota clinica inventada Tejon-41";
    private static final String SUBSTANCE = "Sustancia inventada Okapi-41";
    private static final String ALLERGY_NOTES = "Nota de alergia inventada Coati-41";
    private static final String TEXT_BODY = "Texto legal inventado Pangolin-41";

    private static final String[] VALUES = {
        GIVEN_NAME,
        FAMILY_NAME,
        NATIONAL_ID,
        PHONE,
        EMAIL,
        ADDRESS,
        CITY,
        PROVINCE,
        CONTACT_NAME,
        WITHDRAWN_CONTACT_NAME,
        FIRST_CONDITIONS,
        CONDITIONS,
        MEDICATIONS,
        HISTORY_NOTES,
        SUBSTANCE,
        ALLERGY_NOTES,
        TEXT_BODY
    };

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private PatientContactRepository contacts;

    @Autowired
    private ClinicSettingsRepository settings;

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
                CLINIC_A, OWNER_DENTIST, java.util.Set.of(ClinicRole.ADMIN_CLINICA, ClinicRole.ODONTOLOGO), true);
        IdentityTestDatabase.insertMembership(
                CLINIC_A, OWNER_HYGIENIST, java.util.Set.of(ClinicRole.ADMIN_CLINICA, ClinicRole.HIGIENISTA), true);
        IdentityTestDatabase.insertMembership(
                CLINIC_B, OWNER_DENTIST_B, java.util.Set.of(ClinicRole.ADMIN_CLINICA, ClinicRole.ODONTOLOGO), true);
        // The platform creates each clinic with its settings (M01-T05); clinic A keeps records 15 years.
        createSettings(CLINIC_A, 15);
        createSettings(CLINIC_B, null);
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
                "clinic_settings",
                "clinic_membership"));
        IdentityTestDatabase.deleteUsers(USERS);
    }

    // Roles

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN_CLINICA+ODONTOLOGO", "ADMIN_CLINICA+HIGIENISTA"})
    void clinicalAdministratorsExport(String role) {
        String patient = newPatient();

        MvcTestResult result = export(BY_ROLE.get(role), CLINIC_A, patient);

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(JsonPath.<String>read(body(result), "$.patient.id")).isEqualTo(patient);
    }

    /** The administrator alone does not see health data, and a clinical role alone does not see deactivated patients. */
    @ParameterizedTest
    @ValueSource(strings = {"ADMIN_CLINICA", "ODONTOLOGO", "HIGIENISTA", "RECEPCION", "FACTURACION"})
    void otherRolesDoNotExportAndTheirAttemptIsAudited(String role) throws SQLException {
        UUID user = BY_ROLE.get(role);
        String patient = newPatient();

        MvcTestResult attempt = export(user, CLINIC_A, patient);

        assertForbidden(attempt);
        assertThat(body(attempt)).doesNotContain(GIVEN_NAME, "formatVersion");
        assertThat(AuditLogDatabase.entries(CLINIC_A, UUID.fromString(patient)))
                .filteredOn(entry -> entry.entityType().equals("PATIENT_EXPORT"))
                .extracting(StoredEntry::action, StoredEntry::outcome, StoredEntry::actorId)
                .containsExactly(tuple("READ", "DENIED", user));
    }

    // The file

    @Test
    void theExportIsAJsonAttachmentNamedByTheRecordNumberAndNeverCached() {
        String patient = newPatient();
        long recordNumber = recordNumberOf(patient);

        MvcTestResult result = export(OWNER_DENTIST, CLINIC_A, patient);

        assertThat(result).hasStatus(HttpStatus.OK).hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
        assertThat(result.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION))
                .isEqualTo("attachment; filename=\"paciente-" + recordNumber + ".json\"");
        assertThat(result.getResponse().getHeaders(HttpHeaders.CACHE_CONTROL)).containsExactly("no-store");
        String body = body(result);
        assertThat(JsonPath.<Integer>read(body, "$.formatVersion")).isEqualTo(1);
        assertThat(Instant.parse(JsonPath.read(body, "$.generatedAt")))
                .isBetween(Instant.now().minusSeconds(60), Instant.now());
        assertThat(JsonPath.<String>read(body, "$.clinicId")).isEqualTo(CLINIC_A.toString());
    }

    @Test
    void theExportHoldsEverySectionWithTheFullHistory() {
        String patient = fullPatient();

        String body = body(export(OWNER_DENTIST, CLINIC_A, patient));

        // The administrative record, with the document decrypted.
        assertThat(JsonPath.<String>read(body, "$.patient.givenName")).isEqualTo(GIVEN_NAME);
        assertThat(JsonPath.<String>read(body, "$.patient.familyName")).isEqualTo(FAMILY_NAME);
        assertThat(JsonPath.<String>read(body, "$.patient.nationalId")).isEqualTo(NATIONAL_ID);
        assertThat(JsonPath.<String>read(body, "$.patient.phone")).isEqualTo(PHONE);
        assertThat(JsonPath.<String>read(body, "$.patient.email")).isEqualTo(EMAIL);
        assertThat(JsonPath.<String>read(body, "$.patient.addressLine")).isEqualTo(ADDRESS);
        assertThat(JsonPath.<String>read(body, "$.patient.city")).isEqualTo(CITY);
        assertThat(JsonPath.<String>read(body, "$.patient.province")).isEqualTo(PROVINCE);
        assertThat(JsonPath.<String>read(body, "$.patient.preferredLanguage")).isEqualTo("es");
        assertThat(JsonPath.<Object>read(body, "$.patient.deactivatedAt")).isNull();
        // Every contact, withdrawn ones too.
        assertThat(JsonPath.<List<String>>read(body, "$.contacts[*].name"))
                .containsExactlyInAnyOrder(CONTACT_NAME, WITHDRAWN_CONTACT_NAME);
        assertThat(JsonPath.<List<Object>>read(
                        body, "$.contacts[?(@.name == '" + WITHDRAWN_CONTACT_NAME + "')].deletedAt"))
                .singleElement()
                .isNotNull();
        // The medical history and every version of it.
        assertThat(JsonPath.<String>read(body, "$.medicalHistory.current.conditions"))
                .isEqualTo(CONDITIONS);
        assertThat(JsonPath.<List<String>>read(body, "$.medicalHistory.versions[*].change"))
                .containsExactly("CREATED", "UPDATED");
        assertThat(JsonPath.<List<String>>read(body, "$.medicalHistory.versions[*].conditions"))
                .containsExactly(FIRST_CONDITIONS, CONDITIONS);
        assertThat(JsonPath.<List<String>>read(body, "$.medicalHistory.versions[*].createdBy"))
                .containsOnly(DENTIST.toString());
        // The withdrawn allergy, with its versions and the reason.
        assertThat(JsonPath.<String>read(body, "$.allergies[0].substance")).isEqualTo(SUBSTANCE);
        assertThat(JsonPath.<Object>read(body, "$.allergies[0].deletedAt")).isNotNull();
        assertThat(JsonPath.<List<String>>read(body, "$.allergies[0].versions[*].change"))
                .containsExactly("CREATED", "WITHDRAWN");
        assertThat(JsonPath.<List<String>>read(body, "$.allergies[0].versions[*].withdrawalReason"))
                .containsExactly(null, "ENTERED_IN_ERROR");
        // The grant and the revocation, in order, and the text that was granted.
        assertThat(JsonPath.<List<String>>read(body, "$.consents.records[*].action"))
                .containsExactly("GRANTED", "REVOKED");
        assertThat(JsonPath.<List<String>>read(body, "$.consents.texts[*].body"))
                .containsExactly(TEXT_BODY);
        assertThat(JsonPath.<String>read(body, "$.consents.records[0].consentTextId"))
                .isEqualTo(JsonPath.<String>read(body, "$.consents.texts[0].id"));
        // The deactivation and the reactivation.
        assertThat(JsonPath.<List<String>>read(body, "$.statusChanges[*].action"))
                .containsExactly("DEACTIVATED", "REACTIVATED");
        assertThat(JsonPath.<List<String>>read(body, "$.statusChanges[*].reason"))
                .containsExactly("TRANSFERRED", "PATIENT_RETURNED");
        assertThat(JsonPath.<List<String>>read(body, "$.statusChanges[*].createdBy"))
                .containsExactly(RECEPTIONIST.toString(), ADMIN.toString());
        // The retention period, as the retention endpoint calculates it.
        assertThat(JsonPath.<String>read(body, "$.retention.lastCareSource")).isEqualTo("CLINICAL_RECORD");
        assertThat(JsonPath.<Integer>read(body, "$.retention.retentionYears")).isEqualTo(15);
        LocalDate lastCare = LocalDate.parse(JsonPath.read(body, "$.retention.lastCareDate"));
        assertThat(LocalDate.parse(JsonPath.read(body, "$.retention.eligibleFrom")))
                .isEqualTo(lastCare.plusYears(15));
    }

    @Test
    void aDeactivatedPatientIsExportedWithWhenAndWhy() {
        String patient = newPatient();
        assertThat(deactivate(RECEPTIONIST, patient, "DECEASED")).hasStatus(HttpStatus.NO_CONTENT);

        MvcTestResult result = export(OWNER_HYGIENIST, CLINIC_A, patient);

        assertThat(result).hasStatus(HttpStatus.OK);
        String body = body(result);
        assertThat(JsonPath.<Object>read(body, "$.patient.deactivatedAt")).isNotNull();
        assertThat(JsonPath.<String>read(body, "$.patient.deactivationReason")).isEqualTo("DECEASED");
        assertThat(JsonPath.<List<String>>read(body, "$.statusChanges[*].action"))
                .containsExactly("DEACTIVATED");
    }

    /**
     * The format's field names, pinned: renaming, adding or removing one is a change of the documented format
     * ({@code docs/operaciones/exportacion-datos-paciente.md}), and an incompatible one raises {@code formatVersion}.
     */
    @Test
    void theFieldNamesOfTheFormatArePinned() {
        String patient = fullPatient();

        MvcTestResult result = export(OWNER_DENTIST, CLINIC_A, patient);

        TreeSet<String> paths = new TreeSet<>();
        collectPaths("$", json.readValue(result.getResponse().getContentAsByteArray(), Object.class), paths);
        assertThat(paths)
                .containsExactlyElementsOf(new TreeSet<>(List.of(
                        "$.formatVersion",
                        "$.generatedAt",
                        "$.clinicId",
                        "$.patient",
                        "$.patient.id",
                        "$.patient.recordNumber",
                        "$.patient.givenName",
                        "$.patient.familyName",
                        "$.patient.birthDate",
                        "$.patient.sex",
                        "$.patient.nationalId",
                        "$.patient.phone",
                        "$.patient.email",
                        "$.patient.addressLine",
                        "$.patient.postalCode",
                        "$.patient.city",
                        "$.patient.province",
                        "$.patient.countryCode",
                        "$.patient.preferredLanguage",
                        "$.patient.createdAt",
                        "$.patient.updatedAt",
                        "$.patient.deactivatedAt",
                        "$.patient.deactivationReason",
                        "$.contacts",
                        "$.contacts[*].id",
                        "$.contacts[*].kind",
                        "$.contacts[*].name",
                        "$.contacts[*].phone",
                        "$.contacts[*].createdAt",
                        "$.contacts[*].updatedAt",
                        "$.contacts[*].deletedAt",
                        "$.medicalHistory",
                        "$.medicalHistory.current",
                        "$.medicalHistory.current.id",
                        "$.medicalHistory.current.conditions",
                        "$.medicalHistory.current.medications",
                        "$.medicalHistory.current.notes",
                        "$.medicalHistory.current.noKnownAllergiesConfirmedAt",
                        "$.medicalHistory.current.noKnownAllergiesConfirmedBy",
                        "$.medicalHistory.current.createdAt",
                        "$.medicalHistory.current.updatedAt",
                        "$.medicalHistory.current.deletedAt",
                        "$.medicalHistory.versions",
                        "$.medicalHistory.versions[*].recordVersion",
                        "$.medicalHistory.versions[*].change",
                        "$.medicalHistory.versions[*].conditions",
                        "$.medicalHistory.versions[*].medications",
                        "$.medicalHistory.versions[*].notes",
                        "$.medicalHistory.versions[*].noKnownAllergiesConfirmedAt",
                        "$.medicalHistory.versions[*].noKnownAllergiesConfirmedBy",
                        "$.medicalHistory.versions[*].createdAt",
                        "$.medicalHistory.versions[*].createdBy",
                        "$.allergies",
                        "$.allergies[*].id",
                        "$.allergies[*].substance",
                        "$.allergies[*].severity",
                        "$.allergies[*].notes",
                        "$.allergies[*].createdAt",
                        "$.allergies[*].updatedAt",
                        "$.allergies[*].deletedAt",
                        "$.allergies[*].versions",
                        "$.allergies[*].versions[*].recordVersion",
                        "$.allergies[*].versions[*].change",
                        "$.allergies[*].versions[*].substance",
                        "$.allergies[*].versions[*].severity",
                        "$.allergies[*].versions[*].notes",
                        "$.allergies[*].versions[*].withdrawalReason",
                        "$.allergies[*].versions[*].createdAt",
                        "$.allergies[*].versions[*].createdBy",
                        "$.consents",
                        "$.consents.records",
                        "$.consents.records[*].id",
                        "$.consents.records[*].sequenceNumber",
                        "$.consents.records[*].purpose",
                        "$.consents.records[*].channel",
                        "$.consents.records[*].action",
                        "$.consents.records[*].obtainedVia",
                        "$.consents.records[*].consentTextId",
                        "$.consents.records[*].representativeContactId",
                        "$.consents.records[*].evidenceDocumentId",
                        "$.consents.records[*].createdAt",
                        "$.consents.records[*].createdBy",
                        "$.consents.texts",
                        "$.consents.texts[*].id",
                        "$.consents.texts[*].purpose",
                        "$.consents.texts[*].language",
                        "$.consents.texts[*].textVersion",
                        "$.consents.texts[*].body",
                        "$.consents.texts[*].createdAt",
                        "$.statusChanges",
                        "$.statusChanges[*].action",
                        "$.statusChanges[*].reason",
                        "$.statusChanges[*].createdAt",
                        "$.statusChanges[*].createdBy",
                        "$.retention",
                        "$.retention.lastCareDate",
                        "$.retention.lastCareSource",
                        "$.retention.retentionYears",
                        "$.retention.eligibleFrom",
                        // Empty here: the patient has no legal hold and is not blocked (M04-T08).
                        "$.legalHolds",
                        "$.erasure",
                        // The documents module pins the fields of each document (DocumentRecordsApiTests).
                        "$.documents",
                        // The scheduling module pins the fields of each appointment (AppointmentsOfPatientTests).
                        "$.appointments")));
        // The document opens with its version, as documented.
        assertThat(body(result)).startsWith("{\"formatVersion\":1,\"generatedAt\":");
    }

    // Audit and storage

    /** One entry for the whole export, none for the reads inside it, and no row stored anywhere else. */
    @Test
    void theExportIsAuditedOnceAndStoresNothing() throws SQLException {
        String patient = fullPatient();
        UUID patientId = UUID.fromString(patient);
        Map<String, Long> rowsBefore = rowCounts();
        long auditBefore = auditEntries();
        List<StoredEntry> entriesBefore = AuditLogDatabase.entries(CLINIC_A, patientId);

        assertThat(export(OWNER_DENTIST, CLINIC_A, patient)).hasStatus(HttpStatus.OK);

        assertThat(rowCounts()).isEqualTo(rowsBefore);
        assertThat(auditEntries()).isEqualTo(auditBefore + 1);
        List<StoredEntry> entriesAfter = AuditLogDatabase.entries(CLINIC_A, patientId);
        assertThat(entriesAfter.subList(0, entriesBefore.size())).isEqualTo(entriesBefore);
        assertThat(entriesAfter.subList(entriesBefore.size(), entriesAfter.size()))
                .extracting(StoredEntry::action, StoredEntry::entityType, StoredEntry::outcome, StoredEntry::actorId)
                .containsExactly(tuple("READ", "PATIENT_EXPORT", "SUCCESS", OWNER_DENTIST));
    }

    // Clinics

    @Test
    void anotherClinicsPatientOrAnUnknownOneIsNotFound() {
        String patient = fullPatient();

        MvcTestResult fromB = export(OWNER_DENTIST_B, CLINIC_B, patient);

        assertThat(fromB)
                .hasStatus(HttpStatus.NOT_FOUND)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .extractingPath("$.title")
                .isEqualTo("Paciente no encontrado");
        assertThat(body(fromB)).doesNotContain(VALUES).doesNotContain("formatVersion");
        assertThat(export(OWNER_DENTIST, CLINIC_A, UUID.randomUUID().toString()))
                .hasStatus(HttpStatus.NOT_FOUND);
        // Not a member of clinic A: the clinic header alone opens nothing.
        assertForbidden(export(OWNER_DENTIST_B, CLINIC_A, patient));
    }

    // Logs

    @Test
    void noExportedValueReachesTheLogNorAnError(CapturedOutput output) {
        String patient = fullPatient();

        assertThat(export(OWNER_DENTIST, CLINIC_A, patient)).hasStatus(HttpStatus.OK);
        List<MvcTestResult> errors = List.of(
                export(DENTIST, CLINIC_A, patient),
                export(OWNER_DENTIST_B, CLINIC_B, patient),
                export(OWNER_DENTIST, CLINIC_A, "not-an-id"));

        assertThat(errors).allSatisfy(error -> {
            assertThat(error.getResponse().getStatus()).isBetween(400, 499);
            assertThat(body(error)).doesNotContain(VALUES);
        });
        assertThat(output.getAll()).doesNotContain(VALUES);
    }

    // Data

    /**
     * A patient with something in every section: two contacts, one withdrawn; a medical history recorded twice; a
     * withdrawn allergy; a consent granted and revoked; a deactivation and a reactivation.
     */
    private String fullPatient() {
        String patient = idOf(send(mvc.post().uri(PATH), RECEPTIONIST, CLINIC_A, """
                {"givenName":"%s","familyName":"%s","birthDate":"1980-01-01","sex":"FEMALE","nationalId":"%s",
                 "phone":"%s","email":"%s","addressLine":"%s","postalCode":"28001","city":"%s","province":"%s",
                 "countryCode":"ES","preferredLanguage":"es"}
                """.formatted(
                        GIVEN_NAME, FAMILY_NAME, NATIONAL_ID, PHONE, EMAIL, ADDRESS, CITY, PROVINCE)));
        addContacts(patient);

        MvcTestResult first = send(
                mvc.put().uri(PATH + "/" + patient + "/medical-history"),
                DENTIST,
                CLINIC_A,
                "{\"conditions\":\"" + FIRST_CONDITIONS + "\",\"medications\":null,\"notes\":null,\"version\":null}");
        assertThat(first).hasStatus(HttpStatus.OK);
        MvcTestResult second = send(
                mvc.put().uri(PATH + "/" + patient + "/medical-history"),
                DENTIST,
                CLINIC_A,
                "{\"conditions\":\"" + CONDITIONS + "\",\"medications\":\"" + MEDICATIONS + "\",\"notes\":\""
                        + HISTORY_NOTES + "\",\"version\":" + JsonPath.read(body(first), "$.version") + "}");
        assertThat(second).hasStatus(HttpStatus.OK);

        MvcTestResult allergy = send(
                mvc.post().uri(PATH + "/" + patient + "/allergies"),
                DENTIST,
                CLINIC_A,
                "{\"substance\":\"" + SUBSTANCE + "\",\"severity\":\"SEVERE\",\"notes\":\"" + ALLERGY_NOTES + "\"}");
        assertThat(allergy).hasStatus(HttpStatus.CREATED);
        assertThat(send(
                        mvc.post()
                                .uri(PATH + "/" + patient + "/allergies/" + JsonPath.read(body(allergy), "$.id")
                                        + "/withdrawal"),
                        DENTIST,
                        CLINIC_A,
                        "{\"reason\":\"ENTERED_IN_ERROR\",\"version\":" + JsonPath.read(body(allergy), "$.version")
                                + "}"))
                .hasStatus(HttpStatus.NO_CONTENT);

        MvcTestResult text = send(
                mvc.post().uri(TEXTS),
                ADMIN,
                CLINIC_A,
                "{\"purpose\":\"APPOINTMENT_REMINDERS\",\"language\":\"es\",\"body\":\"" + TEXT_BODY + "\"}");
        assertThat(text).hasStatus(HttpStatus.CREATED);
        assertThat(send(
                        mvc.post().uri(PATH + "/" + patient + "/consents/grants"),
                        RECEPTIONIST,
                        CLINIC_A,
                        "{\"purpose\":\"APPOINTMENT_REMINDERS\",\"channel\":\"EMAIL\",\"obtainedVia\":\"IN_PERSON\","
                                + "\"consentTextId\":\"" + JsonPath.read(body(text), "$.id") + "\"}"))
                .hasStatus(HttpStatus.CREATED);
        assertThat(send(
                        mvc.post().uri(PATH + "/" + patient + "/consents/revocations"),
                        RECEPTIONIST,
                        CLINIC_A,
                        "{\"purpose\":\"APPOINTMENT_REMINDERS\",\"channel\":\"EMAIL\",\"obtainedVia\":\"PAPER\"}"))
                .hasStatus(HttpStatus.CREATED);

        assertThat(deactivate(RECEPTIONIST, patient, "TRANSFERRED")).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(send(
                        mvc.post().uri(PATH + "/" + patient + "/reactivation"),
                        ADMIN,
                        CLINIC_A,
                        "{\"reason\":\"PATIENT_RETURNED\"}"))
                .hasStatus(HttpStatus.OK);
        return patient;
    }

    /** Contacts have no API yet: stored as the application would, one of them withdrawn. */
    private void addContacts(String patient) {
        TenantContext.runAs(
                CLINIC_A,
                () -> transaction.executeWithoutResult(status -> {
                    PatientContact guardian =
                            new PatientContact(UUID.fromString(patient), PatientContactKind.GUARDIAN, CONTACT_NAME);
                    guardian.setPhone("612000042");
                    contacts.save(guardian);
                    PatientContact withdrawn = new PatientContact(
                            UUID.fromString(patient), PatientContactKind.FAMILY, WITHDRAWN_CONTACT_NAME);
                    withdrawn.markDeleted(Instant.now());
                    contacts.save(withdrawn);
                }));
    }

    private void createSettings(UUID clinic, Integer retentionYears) {
        TenantContext.runAs(
                clinic,
                () -> transaction.executeWithoutResult(status -> {
                    ClinicSettings created = new ClinicSettings(ClinicSettings.DEFAULT_APPOINTMENT_MINUTES);
                    created.setRetentionYears(retentionYears);
                    settings.save(created);
                }));
    }

    /** Every key of the document as a path; the elements of an array share one. */
    @SuppressWarnings("unchecked")
    private static void collectPaths(String path, Object value, TreeSet<String> paths) {
        if (value instanceof Map<?, ?> object) {
            ((Map<String, Object>) object).forEach((key, child) -> {
                String childPath = path + "." + key;
                paths.add(childPath);
                collectPaths(childPath, child, paths);
            });
        } else if (value instanceof List<?> array) {
            array.forEach(element -> collectPaths(path + "[*]", element, paths));
        }
    }

    /** The rows of clinic A in each of {@link #DATA_TABLES}, as the owner sees them. */
    private static Map<String, Long> rowCounts() throws SQLException {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : DATA_TABLES) {
            counts.put(table, count("SELECT count(*) FROM " + table + " WHERE tenant_id = ?"));
        }
        return counts;
    }

    /** Every audit entry of clinic A, about whatever record. */
    private static long auditEntries() throws SQLException {
        return count("SELECT count(*) FROM audit_log WHERE tenant_id = ?");
    }

    private static long count(String sql) throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner()) {
            try (PreparedStatement statement =
                    connection.prepareStatement("SELECT set_config('app.tenant_id', ?, false)")) {
                statement.setString(1, CLINIC_A.toString());
                statement.execute();
            }
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setObject(1, CLINIC_A);
                try (ResultSet rows = statement.executeQuery()) {
                    rows.next();
                    return rows.getLong(1);
                }
            }
        }
    }

    // Requests

    /** A new invented patient of clinic A, admitted by its receptionist. */
    private String newPatient() {
        return idOf(send(
                mvc.post().uri(PATH),
                RECEPTIONIST,
                CLINIC_A,
                "{\"givenName\":\"" + GIVEN_NAME + "\",\"familyName\":\"" + FAMILY_NAME + "\"}"));
    }

    private long recordNumberOf(String patient) {
        MvcTestResult details = mvc.get()
                .uri(PATH + "/" + patient)
                .header(
                        HttpHeaders.AUTHORIZATION,
                        TestTokens.token(RECEPTIONIST).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .exchange();
        assertThat(details).hasStatus(HttpStatus.OK);
        return JsonPath.<Number>read(body(details), "$.recordNumber").longValue();
    }

    private MvcTestResult deactivate(UUID user, String patient, String reason) {
        return send(
                mvc.post().uri(PATH + "/" + patient + "/deactivation"),
                user,
                CLINIC_A,
                "{\"reason\":\"" + reason + "\"}");
    }

    private MvcTestResult export(UUID user, UUID clinic, String patient) {
        return mvc.get()
                .uri(PATH + "/" + patient + "/export")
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
