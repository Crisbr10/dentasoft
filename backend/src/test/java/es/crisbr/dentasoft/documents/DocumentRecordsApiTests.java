package es.crisbr.dentasoft.documents;

import static es.crisbr.dentasoft.SecurityResponses.assertForbidden;
import static es.crisbr.dentasoft.TestPostgresConfiguration.connectAsOwner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.jayway.jsonpath.JsonPath;
import es.crisbr.dentasoft.IntegrationTest;
import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.TestTokens;
import es.crisbr.dentasoft.audit.AuditLogDatabase;
import es.crisbr.dentasoft.audit.AuditLogDatabase.StoredEntry;
import es.crisbr.dentasoft.identity.ClinicRole;
import es.crisbr.dentasoft.identity.IdentityTestDatabase;
import es.crisbr.dentasoft.patients.PatientDataExportSection;
import es.crisbr.dentasoft.shared.ApiSecurity;
import es.crisbr.dentasoft.tenancy.ClinicTransactions;
import es.crisbr.dentasoft.tenancy.TenancyTestDatabase;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

/**
 * The documents of a patient once uploaded (M05-T02, ADR 0033): the list each role sees, the deactivation with a
 * reason, and the quarantine of the administrator. Clinical documents exist only for {@code ODONTOLOGO} and {@code
 * HIGIENISTA}; nothing crosses clinics.
 *
 * <p>Every value is invented.
 */
@IntegrationTest
@AutoConfigureMockMvc
@Import(InMemoryDocumentStorage.Configuration.class)
class DocumentRecordsApiTests {

    private static final String PATIENTS = "/api/v1/clinic/patients";
    private static final String QUARANTINE = "/api/v1/clinic/documents/quarantine";

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d6a1");
    private static final UUID RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d6a2");
    private static final UUID DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d6a3");
    private static final UUID HYGIENIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d6a4");
    private static final UUID BILLING = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d6a5");
    private static final UUID ADMIN_B = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d6b1");
    private static final UUID DENTIST_B = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000d6b2");
    private static final List<UUID> USERS =
            List.of(ADMIN, RECEPTIONIST, DENTIST, HYGIENIST, BILLING, ADMIN_B, DENTIST_B);

    private static final byte[] PDF =
            "%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private InMemoryDocumentStorage storage;

    @Autowired
    private List<PatientDataExportSection> exportSections;

    @Autowired
    private JsonMapper objectMapper;

    @Autowired
    private ClinicTransactions transactions;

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
        IdentityTestDatabase.insertMembership(CLINIC_B, DENTIST_B, ClinicRole.ODONTOLOGO, true);
        storage.clear();
    }

    @AfterEach
    void deleteData() throws SQLException {
        storage.clear();
        TenancyTestDatabase.deleteClinicsAnd(List.of(
                "storage_orphan",
                "document",
                "patient_contact",
                "patient_status_change",
                "patient",
                "patient_record_counter",
                "clinic_membership"));
        IdentityTestDatabase.deleteUsers(USERS);
    }

    // The list

    /** Criterion of M05-T02: clinical documents only for the clinical roles, as the medical history. */
    @Test
    void eachRoleSeesItsCategories() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID radiograph = clean(upload(DENTIST, patient, "RADIOGRAPH", "radiografía.pdf"));
        UUID consent = clean(upload(RECEPTIONIST, patient, "CONSENT", "consentimiento.pdf"));

        assertThat(listed(DENTIST, patient)).containsExactly(consent.toString(), radiograph.toString());
        assertThat(listed(HYGIENIST, patient)).containsExactly(consent.toString(), radiograph.toString());
        assertThat(listed(ADMIN, patient)).containsExactly(consent.toString());
        assertThat(listed(RECEPTIONIST, patient)).containsExactly(consent.toString());
        assertThat(listed(BILLING, patient)).containsExactly(consent.toString());
    }

    /** Only clean or pending documents: a document that is not clean is never shown with the others. */
    @Test
    void quarantinedAndDeactivatedDocumentsAreNotListed() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID pending = upload(DENTIST, patient, "REPORT", "pendiente.pdf");
        UUID infected = scanned(upload(DENTIST, patient, "REPORT", "infectado.pdf"), "INFECTED", "Eicar-Signature");
        UUID failed = scanned(upload(DENTIST, patient, "REPORT", "fallo.pdf"), "SCAN_FAILED", null);
        UUID removed = clean(upload(DENTIST, patient, "REPORT", "duplicado.pdf"));
        assertThat(deactivate(DENTIST, patient, removed, "DUPLICATE")).hasStatus(HttpStatus.NO_CONTENT);

        MvcTestResult list = get(DENTIST, CLINIC_A, documentsPath(patient));

        assertThat(list).hasStatus(HttpStatus.OK);
        assertThat(JsonPath.<List<String>>read(body(list), "$[*].id")).containsExactly(pending.toString());
        assertThat(JsonPath.<List<String>>read(body(list), "$[*].scanStatus")).containsExactly("PENDING_SCAN");
        assertThat(List.of(infected, failed))
                .allSatisfy(id -> assertThat(body(list)).doesNotContain(id.toString()));
    }

    @Test
    void readingTheListIsAudited() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);

        assertThat(get(DENTIST, CLINIC_A, documentsPath(patient))).hasStatus(HttpStatus.OK);

        assertThat(AuditLogDatabase.entries(CLINIC_A, UUID.fromString(patient)))
                .filteredOn(entry -> entry.entityType().equals("PATIENT_DOCUMENTS"))
                .extracting(StoredEntry::action, StoredEntry::actorId)
                .containsExactly(tuple("READ", DENTIST));
    }

    /** Criterion of M05-T02: «Test de aislamiento entre clínicas». */
    @Test
    void anotherClinicDoesNotSeeThePatientNorItsDocuments() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID radiograph = clean(upload(DENTIST, patient, "RADIOGRAPH", "radiografía.pdf"));

        assertThat(get(DENTIST_B, CLINIC_B, documentsPath(patient))).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(deactivate(DENTIST_B, CLINIC_B, patient, radiograph, "DUPLICATE"))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(deactivation(radiograph)).isEqualTo("active");
    }

    @Test
    void anUnknownPatientIsNotFound() {
        assertThat(get(DENTIST, CLINIC_A, documentsPath(UUID.randomUUID().toString())))
                .hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void anonymousUsersAreRejected() {
        assertThat(mvc.get().uri(documentsPath(UUID.randomUUID().toString())).exchange())
                .hasStatus(HttpStatus.UNAUTHORIZED);
    }

    // The deactivation

    @Test
    void aDentistDeactivatesADocumentWithItsReason() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID radiograph = clean(upload(DENTIST, patient, "RADIOGRAPH", "radiografía.pdf"));

        assertThat(deactivate(DENTIST, patient, radiograph, "WRONG_PATIENT")).hasStatus(HttpStatus.NO_CONTENT);

        assertThat(deactivation(radiograph)).isEqualTo("WRONG_PATIENT by " + DENTIST);
        assertThat(listed(DENTIST, patient)).isEmpty();
        assertThat(AuditLogDatabase.entries(CLINIC_A, radiograph))
                .filteredOn(entry -> DENTIST.equals(entry.actorId()))
                .extracting(StoredEntry::action)
                .containsExactly("CREATE", "UPDATE");
        // Once deactivated, it is gone: a second deactivation finds nothing.
        assertThat(deactivate(DENTIST, patient, radiograph, "DUPLICATE")).hasStatus(HttpStatus.NOT_FOUND);
        // The content stays, for the physical deletion that the retention decides.
        assertThat(storage.objects()).hasSize(1);
    }

    /** For a role without clinical access a clinical document does not exist: 404, as an unknown one. */
    @ParameterizedTest
    @ValueSource(strings = {"ADMIN_CLINICA", "RECEPCION"})
    void aClinicalDocumentDoesNotExistForOtherRoles(String role) throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID radiograph = clean(upload(DENTIST, patient, "RADIOGRAPH", "radiografía.pdf"));
        UUID user = role.equals("ADMIN_CLINICA") ? ADMIN : RECEPTIONIST;

        MvcTestResult result = deactivate(user, patient, radiograph, "DUPLICATE");

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(body(result)).contains("Documento no encontrado");
        assertThat(deactivation(radiograph)).isEqualTo("active");
    }

    @Test
    void theReceptionDeactivatesAnAdministrativeDocument() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID consent = clean(upload(RECEPTIONIST, patient, "CONSENT", "consentimiento.pdf"));

        assertThat(deactivate(RECEPTIONIST, patient, consent, "ENTERED_IN_ERROR"))
                .hasStatus(HttpStatus.NO_CONTENT);

        assertThat(deactivation(consent)).isEqualTo("ENTERED_IN_ERROR by " + RECEPTIONIST);
    }

    @Test
    void billingCannotDeactivate() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID consent = clean(upload(RECEPTIONIST, patient, "CONSENT", "consentimiento.pdf"));

        assertForbidden(deactivate(BILLING, patient, consent, "DUPLICATE"));
        assertThat(deactivation(consent)).isEqualTo("active");
    }

    @Test
    void aDocumentOfAnotherPatientIsNotFound() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        String other = newPatient(CLINIC_A, DENTIST);
        UUID radiograph = clean(upload(DENTIST, patient, "RADIOGRAPH", "radiografía.pdf"));

        assertThat(deactivate(DENTIST, other, radiograph, "DUPLICATE")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(deactivation(radiograph)).isEqualTo("active");
    }

    /** {@code INFECTED} only for a document in quarantine, and the only reason for it. */
    @Test
    void theInfectedReasonMatchesTheQuarantine() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID clean = clean(upload(DENTIST, patient, "REPORT", "informe.pdf"));
        UUID infected = scanned(upload(DENTIST, patient, "REPORT", "infectado.pdf"), "INFECTED", "Eicar-Signature");

        assertThat(deactivate(DENTIST, patient, clean, "INFECTED")).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(deactivate(DENTIST, patient, infected, "DUPLICATE")).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(deactivation(clean)).isEqualTo("active");
        assertThat(deactivation(infected)).isEqualTo("active");
    }

    @Test
    void aReasonIsRequired() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID radiograph = clean(upload(DENTIST, patient, "RADIOGRAPH", "radiografía.pdf"));

        MvcTestResult result = mvc.post()
                .uri(documentsPath(patient) + "/" + radiograph + "/deactivation")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(DENTIST).bearer())
                .header(ApiSecurity.CLINIC_HEADER, CLINIC_A.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")
                .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(deactivation(radiograph)).isEqualTo("active");
    }

    // The quarantine

    /** Criterion of M05-T02: «Un infectado queda en cuarentena, auditado y visible para el administrador». */
    @Test
    void theAdministratorSeesTheQuarantineWithoutClinicalNames() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID infectedRadiograph =
                scanned(upload(DENTIST, patient, "RADIOGRAPH", "radiografía_ana.pdf"), "INFECTED", "Eicar-Signature");
        UUID failedConsent =
                scanned(upload(RECEPTIONIST, patient, "CONSENT", "consentimiento.pdf"), "SCAN_FAILED", null);
        clean(upload(DENTIST, patient, "REPORT", "informe.pdf"));
        upload(DENTIST, patient, "REPORT", "pendiente.pdf");
        String otherClinicPatient = newPatient(CLINIC_B, DENTIST_B);
        UUID otherClinic = scanned(
                CLINIC_B,
                upload(DENTIST_B, CLINIC_B, otherClinicPatient, "REPORT", "otra.pdf"),
                "INFECTED",
                "Eicar-Signature");

        MvcTestResult result = get(ADMIN, CLINIC_A, QUARANTINE);

        assertThat(result).hasStatus(HttpStatus.OK);
        String body = body(result);
        assertThat(JsonPath.<List<String>>read(body, "$[*].id"))
                .containsExactly(failedConsent.toString(), infectedRadiograph.toString());
        assertThat(JsonPath.<String>read(body, "$[1].scanStatus")).isEqualTo("INFECTED");
        assertThat(JsonPath.<String>read(body, "$[1].signature")).isEqualTo("Eicar-Signature");
        assertThat(JsonPath.<Object>read(body, "$[1].originalName")).isNull();
        assertThat(JsonPath.<String>read(body, "$[0].originalName")).isEqualTo("consentimiento.pdf");
        assertThat(body).doesNotContain("radiografía_ana").doesNotContain(otherClinic.toString());
        assertThat(AuditLogDatabase.entries(CLINIC_A, CLINIC_A))
                .filteredOn(entry -> entry.entityType().equals("DOCUMENT_QUARANTINE"))
                .extracting(StoredEntry::action, StoredEntry::actorId)
                .contains(tuple("READ", ADMIN));
    }

    /** The administrator takes an infected document out of quarantine, clinical or not, with the reason INFECTED. */
    @Test
    void theAdministratorDeactivatesAnInfectedDocument() throws SQLException {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID infected =
                scanned(upload(DENTIST, patient, "RADIOGRAPH", "radiografía.pdf"), "INFECTED", "Eicar-Signature");

        assertThat(deactivate(ADMIN, patient, infected, "INFECTED")).hasStatus(HttpStatus.NO_CONTENT);

        assertThat(deactivation(infected)).isEqualTo("INFECTED by " + ADMIN);
        assertThat(JsonPath.<String>read(body(get(ADMIN, CLINIC_A, QUARANTINE)), "$[0].deletionReason"))
                .isEqualTo("INFECTED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ODONTOLOGO", "RECEPCION", "FACTURACION"})
    void onlyTheAdministratorSeesTheQuarantine(String role) {
        UUID user = switch (role) {
            case "ODONTOLOGO" -> DENTIST;
            case "RECEPCION" -> RECEPTIONIST;
            default -> BILLING;
        };

        assertForbidden(get(user, CLINIC_A, QUARANTINE));
    }

    // The patient's data export

    /**
     * The right of access covers every document of the patient: clinical, quarantined and deactivated ones, with the
     * original name decrypted, and nothing of another clinic. Field names pinned, as the export's format.
     */
    @Test
    void thePatientsExportHasEveryDocument() throws Exception {
        String patient = newPatient(CLINIC_A, DENTIST);
        UUID radiograph = clean(upload(DENTIST, patient, "RADIOGRAPH", "radiografía_eulalia.pdf"));
        UUID infected = scanned(upload(RECEPTIONIST, patient, "CONSENT", "consentimiento.pdf"), "INFECTED", "Eicar");
        UUID removed = clean(upload(DENTIST, patient, "REPORT", "informe.pdf"));
        assertThat(deactivate(DENTIST, patient, removed, "DUPLICATE")).hasStatus(HttpStatus.NO_CONTENT);
        String otherClinicPatient = newPatient(CLINIC_B, DENTIST_B);
        upload(DENTIST_B, CLINIC_B, otherClinicPatient, "REPORT", "otra.pdf");

        // As the export calls it: in a read-only transaction of the active clinic.
        List<?> exported =
                transactions.call(CLINIC_A, () -> (List<?>) documentsSection().content(UUID.fromString(patient)));
        String json = objectMapper.writeValueAsString(exported);

        assertThat(JsonPath.<List<String>>read(json, "$[*].id"))
                .containsExactly(radiograph.toString(), infected.toString(), removed.toString());
        assertThat(JsonPath.<List<String>>read(json, "$[*].originalName"))
                .containsExactly("radiografía_eulalia.pdf", "consentimiento.pdf", "informe.pdf");
        assertThat(JsonPath.<List<String>>read(json, "$[*].scanStatus")).containsExactly("CLEAN", "INFECTED", "CLEAN");
        assertThat(JsonPath.<List<String>>read(json, "$[*].deletionReason")).containsExactly(null, null, "DUPLICATE");
        assertThat(JsonPath.<java.util.Map<String, Object>>read(json, "$[0]").keySet())
                .containsExactly(
                        "id",
                        "category",
                        "originalName",
                        "mediaType",
                        "sizeBytes",
                        "scanStatus",
                        "scannedAt",
                        "createdAt",
                        "createdBy",
                        "deletedAt",
                        "deletionReason");
        assertThat(JsonPath.<String>read(json, "$[0].mediaType")).isEqualTo("application/pdf");
        assertThat(exported.getFirst().toString()).doesNotContain("eulalia");
        // Clinic A never reaches the documents of clinic B's patient, even when asked by its id.
        assertThat(transactions.call(
                        CLINIC_A, () -> (List<?>) documentsSection().content(UUID.fromString(otherClinicPatient))))
                .isEmpty();
        assertThat(transactions.call(
                        CLINIC_B, () -> (List<?>) documentsSection().content(UUID.fromString(otherClinicPatient))))
                .hasSize(1);
    }

    private PatientDataExportSection documentsSection() {
        return exportSections.stream()
                .filter(section -> section.name().equals("documents"))
                .findFirst()
                .orElseThrow();
    }

    // Helpers

    private UUID upload(UUID user, String patient, String category, String name) {
        return upload(user, CLINIC_A, patient, category, name);
    }

    private UUID upload(UUID user, UUID clinic, String patient, String category, String name) {
        MvcTestResult result = mvc.post()
                .uri(documentsPath(patient) + "?category=" + category)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString())
                .header(
                        "X-File-Name",
                        URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20"))
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(PDF)
                .exchange();
        assertThat(result).hasStatus(HttpStatus.CREATED);
        return UUID.fromString(JsonPath.read(body(result), "$.id"));
    }

    private MvcTestResult deactivate(UUID user, String patient, UUID document, String reason) {
        return deactivate(user, CLINIC_A, patient, document, reason);
    }

    private MvcTestResult deactivate(UUID user, UUID clinic, String patient, UUID document, String reason) {
        return mvc.post()
                .uri(documentsPath(patient) + "/" + document + "/deactivation")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"" + reason + "\"}")
                .exchange();
    }

    private List<String> listed(UUID user, String patient) {
        MvcTestResult list = get(user, CLINIC_A, documentsPath(patient));
        assertThat(list).hasStatus(HttpStatus.OK);
        return JsonPath.read(body(list), "$[*].id");
    }

    private MvcTestResult get(UUID user, UUID clinic, String path) {
        return mvc.get()
                .uri(path)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString())
                .exchange();
    }

    private String newPatient(UUID clinic, UUID user) {
        MvcTestResult created = mvc.post()
                .uri(PATIENTS)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"givenName\":\"Ana\",\"familyName\":\"Prueba\"}")
                .exchange();
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return JsonPath.read(body(created), "$.id");
    }

    private static String documentsPath(String patient) {
        return PATIENTS + "/" + patient + "/documents";
    }

    private static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static UUID clean(UUID document) throws SQLException {
        return scanned(document, "CLEAN", null);
    }

    /** Records the scan as the antivirus would have, as the owner: the test has no {@code clamd}. */
    private static UUID scanned(UUID document, String status, String signature) throws SQLException {
        return scanned(CLINIC_A, document, status, signature);
    }

    private static UUID scanned(UUID clinic, UUID document, String status, String signature) throws SQLException {
        try (Connection connection = asOwnerIn(clinic);
                PreparedStatement statement = connection.prepareStatement(
                        "UPDATE document SET scan_status = ?, scan_signature = ?, scanned_at = now(),"
                                + " next_scan_at = NULL, scan_attempts = scan_attempts + 1 WHERE id = ?")) {
            statement.setString(1, status);
            statement.setString(2, signature);
            statement.setObject(3, document);
            assertThat(statement.executeUpdate()).isOne();
        }
        return document;
    }

    /** The owner is subject to row level security too ({@code FORCE}): the clinic is set for the session. */
    private static Connection asOwnerIn(UUID clinic) throws SQLException {
        Connection connection = connectAsOwner();
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, false)")) {
            statement.setString(1, clinic.toString());
            statement.execute();
        }
        return connection;
    }

    /** {@code active}, or the deactivation as {@code REASON by user}. */
    private static String deactivation(UUID document) throws SQLException {
        try (Connection connection = asOwnerIn(CLINIC_A);
                PreparedStatement statement =
                        connection.prepareStatement("SELECT deletion_reason, deleted_by FROM document WHERE id = ?")) {
            statement.setObject(1, document);
            try (ResultSet row = statement.executeQuery()) {
                assertThat(row.next()).isTrue();
                return row.getString(1) == null ? "active" : row.getString(1) + " by " + row.getString(2);
            }
        }
    }
}
