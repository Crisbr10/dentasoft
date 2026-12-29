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
import app.dentasoft.documents.InMemoryDocumentStorage;
import app.dentasoft.documents.internal.InMemoryPatientStorage;
import app.dentasoft.identity.ClinicRole;
import app.dentasoft.identity.IdentityTestDatabase;
import app.dentasoft.patients.persistence.PatientContact;
import app.dentasoft.patients.persistence.PatientContactRepository;
import app.dentasoft.scheduling.OldCancellations;
import app.dentasoft.shared.ApiSecurity;
import app.dentasoft.tenancy.ClinicTransactions;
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
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The legal export of a blocked patient (M04-T08, ADR 0039, S12 and S18): {@code POST
 * /api/v1/clinic/patient-erasures/{patientId}/legal-export}, for a request of an authority or a claim while the
 * patient is blocked and not destroyed yet.
 *
 * <ul>
 *   <li>Only {@code ADMIN_CLINICA}, with a reason of the closed list of legal holds, and audited.
 *   <li>The same document as the normal export, with every section's data: what the patient's export held before the
 *       block is still there, section by section.
 *   <li>The patient stays hidden everywhere else, the normal export included, also after a legal export.
 *   <li>Not for a patient who is not blocked (they have the normal export), destroyed, or of another clinic.
 * </ul>
 *
 * <p>Every value is invented. Dates in the past are written straight to the database as its owner.
 */
@IntegrationTest
@AutoConfigureMockMvc
@Import(InMemoryPatientStorage.Configuration.class)
class PatientLegalExportApiTests {

    private static final String PATIENTS = "/api/v1/clinic/patients";
    private static final String ERASURES = "/api/v1/clinic/patient-erasures";
    private static final String REASON = "{\"reason\":\"AUTHORITY_REQUEST\"}";

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000f1a1");
    private static final UUID RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000f1a2");
    private static final UUID DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000f1a3");
    private static final UUID HYGIENIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000f1a4");
    private static final UUID BILLING = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000f1a5");
    /** An administrator who is also a dentist: the only one the normal export accepts. */
    private static final UUID OWNER_DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000f1a6");

    private static final UUID ADMIN_B = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000f1b1");
    private static final List<UUID> USERS =
            List.of(ADMIN, RECEPTIONIST, DENTIST, HYGIENIST, BILLING, OWNER_DENTIST, ADMIN_B);
    private static final Map<String, UUID> NOT_ADMINS =
            Map.of("ODONTOLOGO", DENTIST, "HIGIENISTA", HYGIENIST, "RECEPCION", RECEPTIONIST, "FACTURACION", BILLING);

    private static final UUID PRACTITIONER = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000f1c1");
    private static final UUID ROOM = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000f1c2");

    /** Admitted long ago: with the platform's 15 years, due since 2020. */
    private static final Instant LONG_AGO = Instant.parse("2005-01-15T10:00:00Z");

    private static final byte[] PDF =
            "%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);

    private static final String GIVEN_NAME = "Eulalia";
    private static final String CONDITIONS = "Antecedente inventado Narval-51";
    private static final String SUBSTANCE = "Sustancia inventada Okapi-51";
    private static final String CONTACT_NAME = "Tutor Inventado Dingo";
    private static final String DOCUMENT_NAME = "informe_inventado_eulalia.pdf";
    private static final String TEXT_BODY = "Texto legal inventado Pangolin-51";

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private ClinicSettingsRepository settings;

    @Autowired
    private PatientContactRepository contacts;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private ClinicTransactions transactions;

    @Autowired
    private List<PatientDataExportSection> sections;

    @Autowired
    private InMemoryDocumentStorage documents;

    @Autowired
    private InMemoryPatientStorage patientStorage;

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
                "storage_orphan",
                "document",
                "consent_record",
                "consent_text",
                "allergy_version",
                "medical_history_version",
                "allergy",
                "medical_history",
                "patient_contact",
                "patient_legal_hold",
                "patient_erasure",
                "patient_status_change",
                "patient",
                "patient_record_counter",
                "clinic_settings",
                "clinic_membership"));
        IdentityTestDatabase.deleteUsers(USERS);
    }

    // The export

    /**
     * Whatever the patient's export held before the block is in the legal export: every section but the ones the
     * block itself changes (the patient's deactivation, their status changes, the record of the block).
     */
    @Test
    void anAdministratorGetsEverySectionOfABlockedPatient() throws SQLException {
        String patient = fullPatient();
        long recordNumber = recordNumberOf(patient);
        String before = body(export(OWNER_DENTIST, patient));
        assertThat(block(ADMIN, patient)).hasStatusOk();

        MvcTestResult result = legalExport(ADMIN, CLINIC_A, patient, REASON);

        assertThat(result).hasStatus(HttpStatus.OK).hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
        assertThat(result.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION))
                .isEqualTo("attachment; filename=\"paciente-" + recordNumber + ".json\"");
        assertThat(result.getResponse().getHeaders(HttpHeaders.CACHE_CONTROL)).containsExactly("no-store");
        String legal = body(result);
        assertThat(JsonPath.<Integer>read(legal, "$.formatVersion")).isEqualTo(1);
        assertThat(JsonPath.<String>read(legal, "$.clinicId")).isEqualTo(CLINIC_A.toString());

        // The same sections, each with what it held.
        Map<String, Object> exportedBefore = JsonPath.read(before, "$");
        Map<String, Object> exportedNow = JsonPath.read(legal, "$");
        assertThat(exportedNow.keySet()).containsExactlyInAnyOrderElementsOf(exportedBefore.keySet());
        Set<String> changedByTheBlock = Set.of("generatedAt", "patient", "statusChanges", "erasure");
        exportedBefore.forEach((section, content) -> {
            if (!changedByTheBlock.contains(section)) {
                assertThat(exportedNow.get(section)).as(section).isEqualTo(content);
            }
        });

        // The patient's record is the same too, but for the deactivation the block made.
        Map<String, Object> patientBefore = JsonPath.read(before, "$.patient");
        Map<String, Object> patientNow = JsonPath.read(legal, "$.patient");
        Set<String> deactivation = Set.of("deactivatedAt", "deactivationReason", "updatedAt");
        patientBefore.forEach((field, value) -> {
            if (!deactivation.contains(field)) {
                assertThat(patientNow.get(field)).as("patient." + field).isEqualTo(value);
            }
        });

        // And they are not empty: the fixture put something in each.
        assertThat(JsonPath.<List<?>>read(legal, "$.contacts")).hasSize(2);
        assertThat(JsonPath.<String>read(legal, "$.medicalHistory.current.conditions"))
                .isEqualTo(CONDITIONS);
        assertThat(JsonPath.<List<String>>read(legal, "$.allergies[*].substance"))
                .containsExactly(SUBSTANCE);
        assertThat(JsonPath.<List<String>>read(legal, "$.consents.records[*].action"))
                .containsExactly("GRANTED");
        assertThat(JsonPath.<List<String>>read(legal, "$.consents.texts[*].body"))
                .containsExactly(TEXT_BODY);
        assertThat(JsonPath.<List<String>>read(legal, "$.legalHolds[*].reason")).containsExactly("CLAIM");
        assertThat(JsonPath.<List<String>>read(legal, "$.documents[*].originalName"))
                .containsExactly(DOCUMENT_NAME);
        assertThat(JsonPath.<List<String>>read(legal, "$.appointments[*].status"))
                .containsExactly("FULFILLED");
        assertThat(JsonPath.<List<String>>read(legal, "$.appointments[0].statusHistory[*].toStatus"))
                .containsExactly("FULFILLED");
    }

    /** A cancellation stored before V034, without origin: in the legal export, and destroyed with the patient. */
    @Test
    void anOldCancellationWithoutOriginIsExportedAndDestroyedWithThePatient() throws SQLException {
        String patient = fullPatient();
        String appointment = owner(CLINIC_A, "SELECT id::text FROM appointment WHERE patient_id = ?", id(patient))
                .getFirst();
        OldCancellations.insert(CLINIC_A, id(appointment));
        assertThat(block(ADMIN, patient)).hasStatusOk();

        String legal = body(legalExport(ADMIN, CLINIC_A, patient, REASON));

        String cancellation = "$.appointments[0].statusHistory[?(@.toStatus == 'CANCELLED')]";
        assertThat(JsonPath.<List<Map<String, Object>>>read(legal, cancellation))
                .singleElement()
                .satisfies(entry -> assertThat(entry).containsEntry("cancellationOrigin", null));

        destroy(patient);
        assertThat(owner(CLINIC_A, "SELECT count(*)::text FROM appointment_status_history"))
                .containsExactly("0");
    }

    @Test
    void theLegalExportShowsTheBlockedPatientAndTheirBlock() throws SQLException {
        String patient = fullPatient();
        assertThat(block(ADMIN, patient)).hasStatusOk();

        String legal = body(legalExport(ADMIN, CLINIC_A, patient, REASON));

        assertThat(JsonPath.<String>read(legal, "$.patient.id")).isEqualTo(patient);
        assertThat(JsonPath.<String>read(legal, "$.patient.givenName")).isEqualTo(GIVEN_NAME);
        assertThat(JsonPath.<String>read(legal, "$.patient.deactivationReason")).isEqualTo("RETENTION_EXPIRED");
        assertThat(JsonPath.<String>read(legal, "$.patient.deactivatedAt")).isNotNull();
        assertThat(JsonPath.<List<String>>read(legal, "$.statusChanges[*].reason"))
                .endsWith("RETENTION_EXPIRED");
        assertThat(JsonPath.<String>read(legal, "$.erasure.patientId")).isEqualTo(patient);
        assertThat(JsonPath.<String>read(legal, "$.erasure.blockedBy")).isEqualTo(ADMIN.toString());
        assertThat(JsonPath.<String>read(legal, "$.erasure.destroyedAt")).isNull();
        // What the block froze, and where the date comes from.
        assertThat(JsonPath.<String>read(legal, "$.retention.lastCareDate")).isEqualTo("2010-03-01");
        assertThat(JsonPath.<String>read(legal, "$.retention.lastCareSource")).isEqualTo("APPOINTMENT_ATTENDED");
        assertThat(JsonPath.<Integer>read(legal, "$.retention.retentionYears")).isEqualTo(15);
        assertThat(JsonPath.<String>read(legal, "$.retention.eligibleFrom")).isEqualTo("2025-03-01");
    }

    /** A patient's retention counts from the clinical record when nothing later was attended. */
    @Test
    void theRetentionOfAPatientWithoutAppointmentsComesFromTheirRecords() throws SQLException {
        String patient = oldPatient();
        addAllergy(patient);
        assertThat(block(ADMIN, patient)).hasStatusOk();

        String legal = body(legalExport(ADMIN, CLINIC_A, patient, REASON));

        assertThat(JsonPath.<String>read(legal, "$.retention.lastCareDate")).isEqualTo("2005-01-15");
        assertThat(JsonPath.<String>read(legal, "$.retention.lastCareSource")).isEqualTo("CLINICAL_RECORD");
        assertThat(JsonPath.<String>read(legal, "$.retention.eligibleFrom")).isEqualTo("2020-01-15");
        assertThat(JsonPath.<List<?>>read(legal, "$.appointments")).isEmpty();
        assertThat(JsonPath.<List<?>>read(legal, "$.documents")).isEmpty();
    }

    // The reason

    @Test
    void theReasonIsMandatoryAndOneOfTheClosedList() throws SQLException {
        String patient = oldPatient();
        assertThat(block(ADMIN, patient)).hasStatusOk();

        for (String invalid : List.of("{}", "{\"reason\":null}", "{\"reason\":\"CURIOSITY\"}", "{\"reason\":\"\"}")) {
            assertThat(legalExport(ADMIN, CLINIC_A, patient, invalid))
                    .as(invalid)
                    .hasStatus(HttpStatus.BAD_REQUEST);
        }
        assertThat(legalExport(ADMIN, CLINIC_A, patient, "")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(AuditLogDatabase.entries(CLINIC_A, id(patient)))
                .filteredOn(entry -> entry.entityType().equals("BLOCKED_PATIENT_EXPORT"))
                .isEmpty();
        for (String reason : List.of("CLAIM", "JUDICIAL_PROCEEDING", "AUTHORITY_REQUEST")) {
            assertThat(legalExport(ADMIN, CLINIC_A, patient, "{\"reason\":\"" + reason + "\"}"))
                    .as(reason)
                    .hasStatusOk();
        }
    }

    // Audit

    /**
     * Each legal export leaves one entry of its own type, apart from the normal export's: the patient is only
     * reachable through it, never through {@code PATIENT_EXPORT}. The database adds one with the reason.
     */
    @Test
    void eachLegalExportIsAudited() throws SQLException {
        String patient = oldPatient();
        assertThat(block(ADMIN, patient)).hasStatusOk();

        assertThat(legalExport(ADMIN, CLINIC_A, patient, REASON)).hasStatusOk();

        assertThat(AuditLogDatabase.entries(CLINIC_A, id(patient)))
                .filteredOn(entry -> entry.entityType().equals("BLOCKED_PATIENT_EXPORT"))
                .extracting(StoredEntry::actorType, StoredEntry::actorId, StoredEntry::action, StoredEntry::outcome)
                .containsExactly(tuple("USER", ADMIN, "READ", "SUCCESS"));
        // And why, written by the database: the reason is a code of a closed list.
        assertThat(AuditLogDatabase.entries(CLINIC_A, id(patient)))
                .filteredOn(entry -> entry.details() != null && entry.details().contains("BLOCKED_PATIENT_EXPORTED"))
                .extracting(StoredEntry::actorId, StoredEntry::action, StoredEntry::entityType, StoredEntry::details)
                .containsExactly(tuple(
                        ADMIN,
                        "READ",
                        "PATIENT",
                        "{\"reason\": \"AUTHORITY_REQUEST\", \"subtype\": \"BLOCKED_PATIENT_EXPORTED\"}"));
        assertThat(AuditLogDatabase.entries(CLINIC_A, id(patient)))
                .filteredOn(entry -> entry.entityType().equals("PATIENT_EXPORT"))
                .isEmpty();
    }

    // Who

    @Test
    void onlyTheClinicsAdministratorExportsABlockedPatient() throws SQLException {
        String patient = oldPatient();
        assertThat(block(ADMIN, patient)).hasStatusOk();

        NOT_ADMINS.forEach((role, user) -> {
            MvcTestResult attempt = legalExport(user, CLINIC_A, patient, REASON);
            assertForbidden(attempt);
            assertThat(body(attempt)).doesNotContain(GIVEN_NAME, "formatVersion");
        });

        // The refusals are recorded, with no data.
        assertThat(AuditLogDatabase.entries(CLINIC_A, id(patient)))
                .filteredOn(entry -> entry.entityType().equals("BLOCKED_PATIENT_EXPORT"))
                .extracting(StoredEntry::actorId, StoredEntry::outcome)
                .containsExactlyInAnyOrder(
                        tuple(DENTIST, "DENIED"),
                        tuple(HYGIENIST, "DENIED"),
                        tuple(RECEPTIONIST, "DENIED"),
                        tuple(BILLING, "DENIED"));
    }

    /** The administrator needs no clinical role: the legal export is the clinic's duty, not a clinical consultation. */
    @Test
    void anAdministratorWithAClinicalRoleExportsToo() throws SQLException {
        String patient = oldPatient();
        assertThat(block(ADMIN, patient)).hasStatusOk();

        assertThat(legalExport(OWNER_DENTIST, CLINIC_A, patient, REASON)).hasStatusOk();
    }

    // Which patients

    @Test
    void aPatientWhoIsNotBlockedHasTheNormalExportInstead() throws SQLException {
        String inUse = oldPatient();
        String deactivated = oldPatient();
        assertThat(send(
                        mvc.post().uri(PATIENTS + "/" + deactivated + "/deactivation"),
                        ADMIN,
                        CLINIC_A,
                        "{\"reason\":\"PATIENT_REQUEST\"}"))
                .hasStatus(HttpStatus.NO_CONTENT);

        assertThat(legalExport(ADMIN, CLINIC_A, inUse, REASON)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(legalExport(ADMIN, CLINIC_A, deactivated, REASON)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(legalExport(ADMIN, CLINIC_A, UUID.randomUUID().toString(), REASON))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(export(OWNER_DENTIST, deactivated)).hasStatusOk();
    }

    @Test
    void aBlockedPatientOfAnotherClinicIsNotFound() throws SQLException {
        String patient = oldPatient();
        assertThat(block(ADMIN, patient)).hasStatusOk();

        MvcTestResult other = legalExport(ADMIN_B, CLINIC_B, patient, REASON);

        assertThat(other).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(body(other)).doesNotContain(GIVEN_NAME, "formatVersion");
        assertThat(legalExport(ADMIN, CLINIC_A, patient, REASON)).hasStatusOk();
    }

    @Test
    void aDestroyedPatientIsNotFound() throws SQLException {
        String patient = oldPatient();
        assertThat(block(ADMIN, patient)).hasStatusOk();
        assertThat(legalExport(ADMIN, CLINIC_A, patient, REASON)).hasStatusOk();
        destroy(patient);

        MvcTestResult result = legalExport(ADMIN, CLINIC_A, patient, REASON);

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(body(result)).doesNotContain(GIVEN_NAME, "formatVersion");
    }

    // Hiding

    @Test
    void theNormalExportAndEveryOtherRouteKeepHidingABlockedPatient() throws SQLException {
        String patient = fullPatient();
        String appointment = owner(CLINIC_A, "SELECT id::text FROM appointment WHERE patient_id = ?", id(patient))
                .getFirst();
        assertThat(block(ADMIN, patient)).hasStatusOk();

        // Before and after a legal export alike: it opens nothing for the other routes.
        for (int times = 0; times < 2; times++) {
            assertThat(export(OWNER_DENTIST, patient)).hasStatus(HttpStatus.NOT_FOUND);
            assertThat(get(PATIENTS + "/" + patient, ADMIN, CLINIC_A)).hasStatus(HttpStatus.NOT_FOUND);
            assertThat(get(PATIENTS + "/" + patient + "/retention", ADMIN, CLINIC_A))
                    .hasStatus(HttpStatus.NOT_FOUND);
            assertThat(get("/api/v1/clinic/appointments/" + appointment, ADMIN, CLINIC_A))
                    .hasStatus(HttpStatus.NOT_FOUND);
            assertThat(JsonPath.<List<String>>read(
                            body(get("/api/v1/clinic/appointments?patientId=" + patient, ADMIN, CLINIC_A)),
                            "$.content[*].id"))
                    .isEmpty();
            assertThat(JsonPath.<List<String>>read(
                            body(send(mvc.post().uri(PATIENTS + "/search"), ADMIN, CLINIC_A, "{\"status\":\"ALL\"}")),
                            "$.content[*].id"))
                    .doesNotContain(patient);
            assertThat(legalExport(ADMIN, CLINIC_A, patient, REASON)).hasStatusOk();
        }
    }

    /**
     * The sections themselves keep hiding the data of a blocked patient: only {@code contentOfBlocked} reaches it, and
     * only in the legal export.
     */
    @Test
    void onlyTheBlockedReadOfASectionReachesTheDataOfABlockedPatient() throws SQLException {
        String patient = fullPatient();
        assertThat(block(ADMIN, patient)).hasStatusOk();

        for (String name : List.of("patient", "appointments", "documents")) {
            PatientDataExportSection section = section(name);
            assertThat(isEmpty(transactions.call(CLINIC_A, () -> readHidden(section, patient))))
                    .as(name + " is hidden")
                    .isTrue();
            assertThat(isEmpty(transactions.call(CLINIC_A, () -> section.contentOfBlocked(id(patient)))))
                    .as(name + " of a blocked patient")
                    .isFalse();
        }
    }

    // Data

    /** Destroys a blocked patient, once their blocking period has ended. */
    private void destroy(String patient) throws SQLException {
        owner(CLINIC_A, "UPDATE clinic_settings SET erasure_blocking_months = 1");
        owner(
                CLINIC_A,
                "UPDATE patient_erasure SET blocked_at = now() - make_interval(months => 2) WHERE patient_id = ?",
                id(patient));
        assertThat(send(
                        mvc.post().uri(ERASURES + "/destructions"),
                        ADMIN,
                        CLINIC_A,
                        "{\"patientIds\":[\"" + patient + "\"]}"))
                .hasStatusOk();
    }

    private PatientDataExportSection section(String name) {
        return sections.stream()
                .filter(section -> section.name().equals(name))
                .findFirst()
                .orElseThrow();
    }

    /** What the section's normal read gives for the patient: nothing, or a refusal for the patient section. */
    private static Object readHidden(PatientDataExportSection section, String patient) {
        try {
            return section.content(id(patient));
        } catch (RuntimeException notFound) {
            return List.of();
        }
    }

    private static boolean isEmpty(Object content) {
        return content instanceof List<?> list && list.isEmpty();
    }

    /**
     * A patient, admitted long ago, with something in every section: two contacts (one withdrawn), a medical history,
     * an allergy, a consent, a released legal hold, an attended appointment with its status, and a document.
     */
    private String fullPatient() throws SQLException {
        String patient = newPatient();
        owner(CLINIC_A, "UPDATE patient SET created_at = ? WHERE id = ?", Timestamp.from(LONG_AGO), id(patient));
        addContacts(patient);
        assertThat(send(mvc.put().uri(PATIENTS + "/" + patient + "/medical-history"), DENTIST, CLINIC_A, """
                        {"conditions":"%s","medications":null,"notes":null,"version":null}""".formatted(
                                CONDITIONS)))
                .hasStatus(HttpStatus.OK);
        addAllergy(patient);
        owner(
                CLINIC_A,
                "UPDATE medical_history_version SET created_at = ? WHERE medical_history_id IN"
                        + " (SELECT id FROM medical_history WHERE patient_id = ?)",
                Timestamp.from(LONG_AGO),
                id(patient));

        MvcTestResult text = send(
                mvc.post().uri("/api/v1/clinic/consent-texts"),
                ADMIN,
                CLINIC_A,
                "{\"purpose\":\"APPOINTMENT_REMINDERS\",\"language\":\"es\",\"body\":\"" + TEXT_BODY + "\"}");
        assertThat(text).hasStatus(HttpStatus.CREATED);
        assertThat(send(
                        mvc.post().uri(PATIENTS + "/" + patient + "/consents/grants"),
                        RECEPTIONIST,
                        CLINIC_A,
                        "{\"purpose\":\"APPOINTMENT_REMINDERS\",\"channel\":\"EMAIL\",\"obtainedVia\":\"IN_PERSON\","
                                + "\"consentTextId\":\"" + JsonPath.read(body(text), "$.id") + "\"}"))
                .hasStatus(HttpStatus.CREATED);

        MvcTestResult hold = send(mvc.post().uri(PATIENTS + "/" + patient + "/legal-holds"), ADMIN, CLINIC_A, """
                        {"reason":"CLAIM","note":"Reclamación inventada 51/2026"}""");
        assertThat(hold).hasStatus(HttpStatus.CREATED);
        assertThat(send(
                        mvc.post()
                                .uri(PATIENTS + "/" + patient + "/legal-holds/" + JsonPath.read(body(hold), "$.id")
                                        + "/release"),
                        ADMIN,
                        CLINIC_A,
                        ""))
                .hasStatusOk();

        UUID appointment = UUID.randomUUID();
        Instant start = Instant.parse("2010-03-01T10:00:00Z");
        owner(
                CLINIC_A,
                "INSERT INTO appointment (id, tenant_id, patient_id, practitioner_role_id, location_id, starts_at,"
                        + " ends_at, status, visit_type, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, 'FULFILLED', 'CHECK_UP', now(), now())",
                appointment,
                CLINIC_A,
                id(patient),
                PRACTITIONER,
                ROOM,
                Timestamp.from(start),
                Timestamp.from(start.plus(1, ChronoUnit.HOURS)));
        owner(
                CLINIC_A,
                "INSERT INTO appointment_status_history (id, tenant_id, appointment_id, to_status, created_at,"
                        + " updated_at) VALUES (?, ?, ?, 'FULFILLED', now(), now())",
                UUID.randomUUID(),
                CLINIC_A,
                appointment);

        MvcTestResult upload = mvc.post()
                .uri(PATIENTS + "/" + patient + "/documents?category=CONSENT")
                .header(
                        HttpHeaders.AUTHORIZATION,
                        TestTokens.token(RECEPTIONIST).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .header("X-File-Name", DOCUMENT_NAME)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(PDF)
                .exchange();
        assertThat(upload).hasStatus(HttpStatus.CREATED);
        return patient;
    }

    /** An invented patient of clinic A in use, admitted long ago. */
    private String oldPatient() throws SQLException {
        String patient = newPatient();
        owner(CLINIC_A, "UPDATE patient SET created_at = ? WHERE id = ?", Timestamp.from(LONG_AGO), id(patient));
        return patient;
    }

    private String newPatient() {
        // With an email, so a consent for that channel can be recorded.
        MvcTestResult created = send(mvc.post().uri(PATIENTS), RECEPTIONIST, CLINIC_A, """
                {"givenName":"%s","familyName":"Prueba","birthDate":"1980-01-01","sex":"FEMALE",
                 "phone":"612000051","email":"eulalia.exportada@ejemplo.test"}""".formatted(GIVEN_NAME));
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return JsonPath.read(body(created), "$.id");
    }

    /** An invented allergy, recorded long ago: the last care stays the admission. */
    private void addAllergy(String patient) throws SQLException {
        assertThat(send(mvc.post().uri(PATIENTS + "/" + patient + "/allergies"), DENTIST, CLINIC_A, """
                        {"substance":"%s","severity":"MILD","notes":null}""".formatted(
                                SUBSTANCE)))
                .hasStatus(HttpStatus.CREATED);
        owner(
                CLINIC_A,
                "UPDATE allergy_version SET created_at = ? WHERE allergy_id IN (SELECT id FROM allergy WHERE patient_id = ?)",
                Timestamp.from(LONG_AGO),
                id(patient));
    }

    /** Contacts have no API yet: stored as the application would, one of them withdrawn. */
    private void addContacts(String patient) {
        TenantContext.runAs(
                CLINIC_A,
                () -> transaction.executeWithoutResult(status -> {
                    contacts.save(new PatientContact(id(patient), PatientContactKind.GUARDIAN, CONTACT_NAME));
                    PatientContact withdrawn = new PatientContact(id(patient), PatientContactKind.FAMILY, "Familiar");
                    withdrawn.markDeleted(Instant.now());
                    contacts.save(withdrawn);
                }));
    }

    private long recordNumberOf(String patient) throws SQLException {
        return Long.parseLong(owner(CLINIC_A, "SELECT record_number::text FROM patient WHERE id = ?", id(patient))
                .getFirst());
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

    private MvcTestResult block(UUID user, String patient) {
        return send(mvc.post().uri(ERASURES + "/blocks"), user, CLINIC_A, "{\"patientIds\":[\"" + patient + "\"]}");
    }

    private MvcTestResult legalExport(UUID user, UUID clinic, String patient, String body) {
        return send(mvc.post().uri(ERASURES + "/" + patient + "/legal-export"), user, clinic, body);
    }

    /** The normal export of the patient, in clinic A. */
    private MvcTestResult export(UUID user, String patient) {
        return get(PATIENTS + "/" + patient + "/export", user, CLINIC_A);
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
