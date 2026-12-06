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
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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

/**
 * The clinical data of a patient through {@code /api/v1/clinic/patients/{id}/…}, with real tokens and the active clinic
 * checked on every request (M04-T03).
 *
 * <ul>
 *   <li>Every change keeps the previous version intact, and the history shows them all, withdrawals included.
 *   <li>"No known allergies" is an explicit confirmation, cancelled by a new allergy and never inferred.
 *   <li>Only {@code ODONTOLOGO} and {@code HIGIENISTA} read or change anything.
 *   <li>Stale versions are a 409; concurrent changes of one patient never leave an inconsistent status.
 *   <li>Nothing crosses clinics, and no clinical value reaches the log or an error.
 * </ul>
 *
 * <p>Every value is invented.
 */
@IntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ClinicalRecordsApiTests {

    private static final String PATH = "/api/v1/clinic/patients";

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final UUID ADMIN = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000c3a1");
    private static final UUID RECEPTIONIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000c3a2");
    private static final UUID DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000c3a3");
    private static final UUID HYGIENIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000c3a4");
    private static final UUID BILLING = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000c3a5");
    private static final UUID OWNER_DENTIST = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000c3a6");
    private static final UUID DENTIST_B = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000c3b1");
    private static final List<UUID> USERS =
            List.of(ADMIN, RECEPTIONIST, DENTIST, HYGIENIST, BILLING, OWNER_DENTIST, DENTIST_B);

    /** Users with no clinical role: each of them alone gets nothing. */
    private static final Map<String, UUID> WITHOUT_ACCESS =
            Map.of("ADMIN_CLINICA", ADMIN, "RECEPCION", RECEPTIONIST, "FACTURACION", BILLING);

    /** Invented clinical values, unusual enough that they appear somewhere only if something put them there. */
    private static final String CONDITIONS = "Antecedente inventado Quelonio";

    private static final String MEDICATIONS = "Medicación inventada Pangolina";
    private static final String SUBSTANCE = "Sustancia inventada Ornitorrinco";
    private static final String ALLERGY_NOTES = "Reacción inventada Axolote";
    private static final List<String> VALUES = List.of(CONDITIONS, MEDICATIONS, SUBSTANCE, ALLERGY_NOTES);

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private PatientRepository patients;

    @Autowired
    private PatientStatusChangeRepository statusChanges;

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

    // History of changes

    @Test
    void aChangeOfTheMedicalHistoryKeepsThePreviousVersion() {
        String patient = newPatient();

        MvcTestResult first = saveHistory(DENTIST, CLINIC_A, patient, history(CONDITIONS, null, null));
        assertThat(first).hasStatus(HttpStatus.OK);
        assertThat(first).bodyJson().extractingPath("$.version").isEqualTo(0);
        MvcTestResult second = saveHistory(HYGIENIST, CLINIC_A, patient, history("Otro antecedente", MEDICATIONS, 0L));
        assertThat(second).hasStatus(HttpStatus.OK);
        assertThat(second).bodyJson().extractingPath("$.version").isEqualTo(1);

        MvcTestResult history = get(DENTIST, CLINIC_A, PATH + "/" + patient + "/clinical/history");
        assertThat(history).hasStatus(HttpStatus.OK);
        String body = body(history);
        assertThat(JsonPath.<List<Object>>read(body, "$.medicalHistory[*].version"))
                .containsExactly(0, 1);
        assertThat(JsonPath.<List<Object>>read(body, "$.medicalHistory[*].change"))
                .containsExactly("CREATED", "UPDATED");
        assertThat(JsonPath.<List<Object>>read(body, "$.medicalHistory[*].conditions"))
                .containsExactly(CONDITIONS, "Otro antecedente");
        assertThat(JsonPath.<List<Object>>read(body, "$.medicalHistory[*].medications"))
                .containsExactly(null, MEDICATIONS);
        assertThat(JsonPath.<List<Object>>read(body, "$.medicalHistory[*].recordedBy"))
                .containsExactly(DENTIST.toString(), HYGIENIST.toString());
    }

    @Test
    void anUnchangedMedicalHistoryStoresNoNewVersion() {
        String patient = newPatient();
        saveHistory(DENTIST, CLINIC_A, patient, history(CONDITIONS, null, null));

        MvcTestResult same = saveHistory(DENTIST, CLINIC_A, patient, history(CONDITIONS, null, 0L));

        assertThat(same).hasStatus(HttpStatus.OK);
        assertThat(same).bodyJson().extractingPath("$.version").isEqualTo(0);
        assertThat(clinicalHistory(DENTIST, patient, "$.medicalHistory[*].version"))
                .containsExactly(0);
    }

    @Test
    void clinicalTextKeepsLineBreaksButNoOtherControlCharacter() {
        String patient = newPatient();

        MvcTestResult lines = saveHistory(
                DENTIST, CLINIC_A, patient, "{\"conditions\":\"Primera línea\\nSegunda línea\\tcon tabulador\"}");
        MvcTestResult control = saveHistory(DENTIST, CLINIC_A, patient, "{\"notes\":\"Texto\\u0007\",\"version\":0}");

        assertThat(lines).hasStatus(HttpStatus.OK);
        assertThat(lines)
                .bodyJson()
                .extractingPath("$.conditions")
                .isEqualTo("Primera línea\nSegunda línea\tcon tabulador");
        assertThat(control).hasStatus(HttpStatus.BAD_REQUEST);
    }

    // Versions and concurrency

    @Test
    void staleVersionsAreAConflictWithoutClinicalData() {
        String patient = newPatient();
        saveHistory(DENTIST, CLINIC_A, patient, history(CONDITIONS, null, null));
        saveHistory(DENTIST, CLINIC_A, patient, history(CONDITIONS, MEDICATIONS, 0L));
        String allergy = addAllergy(DENTIST, CLINIC_A, patient, allergy(SUBSTANCE, "SEVERE", null));
        assertThat(updateAllergy(DENTIST, CLINIC_A, patient, allergy, allergyChange("MILD", ALLERGY_NOTES, 0)))
                .hasStatus(HttpStatus.OK);

        List<MvcTestResult> conflicts = List.of(
                // Two practitioners read version 0; the second one saves after the first.
                saveHistory(HYGIENIST, CLINIC_A, patient, history("Otro antecedente", null, 0L)),
                // Created meanwhile by someone else.
                saveHistory(HYGIENIST, CLINIC_A, patient, history("Otro antecedente", null, null)),
                updateAllergy(HYGIENIST, CLINIC_A, patient, allergy, allergyChange("MODERATE", null, 0)),
                withdraw(HYGIENIST, CLINIC_A, patient, allergy, "RESOLVED", 0));

        assertThat(conflicts).allSatisfy(conflict -> {
            assertThat(conflict).hasStatus(HttpStatus.CONFLICT);
            assertThat(body(conflict)).doesNotContain(VALUES);
        });
        assertThat(clinicalHistory(DENTIST, patient, "$.medicalHistory[*].version"))
                .containsExactly(0, 1);
        assertThat(clinicalHistory(DENTIST, patient, "$.allergies[*].version")).containsExactly(0, 1);
    }

    @Test
    void twoPractitionersChangingOneAllergyAtOnceGetOneConflict() throws Exception {
        String patient = newPatient();
        String allergy = addAllergy(DENTIST, CLINIC_A, patient, allergy(SUBSTANCE, "SEVERE", null));

        List<MvcTestResult> results = concurrently(
                () -> updateAllergy(DENTIST, CLINIC_A, patient, allergy, allergyChange("MILD", null, 0)),
                () -> updateAllergy(HYGIENIST, CLINIC_A, patient, allergy, allergyChange("MODERATE", null, 0)));

        assertThat(results)
                .extracting(result -> result.getResponse().getStatus())
                .containsExactlyInAnyOrder(HttpStatus.OK.value(), HttpStatus.CONFLICT.value());
        assertThat(clinicalHistory(DENTIST, patient, "$.allergies[*].version")).containsExactly(0, 1);
    }

    /**
     * A practitioner confirms "no known allergies" while another records an allergy, both waiting for the same patient:
     * whichever goes first, the patient ends with the allergy and without the confirmation, never both.
     */
    @Test
    void confirmingNoKnownAllergiesWhileAnotherRecordsOneNeverKeepsBoth() throws Exception {
        String patient = newPatient();
        int confirmed;

        // Holds the patient's lock on a connection of its own (the tests' pool has two), so both requests are waiting
        // for it in the database when it is released.
        try (Connection holder = TestPostgresConfiguration.connectAsApplication();
                ExecutorService executor = Executors.newFixedThreadPool(2)) {
            holder.setAutoCommit(false);
            try (PreparedStatement clinic = holder.prepareStatement("SELECT set_config('app.tenant_id', ?, true)");
                    PreparedStatement lock =
                            holder.prepareStatement("SELECT id FROM patient WHERE id = ? FOR UPDATE")) {
                clinic.setString(1, CLINIC_A.toString());
                clinic.execute();
                lock.setObject(1, UUID.fromString(patient));
                try (ResultSet locked = lock.executeQuery()) {
                    assertThat(locked.next()).isTrue();
                }
            }
            Future<MvcTestResult> confirmation = executor.submit(() -> confirmNoKnownAllergies(DENTIST, patient));
            Future<MvcTestResult> addition = executor.submit(() ->
                    send(mvc.post().uri(allergiesPath(patient)), HYGIENIST, CLINIC_A, allergy(SUBSTANCE, null, null)));
            awaitWaitingForLocks(2);
            holder.commit();

            confirmed = confirmation.get(15, TimeUnit.SECONDS).getResponse().getStatus();
            assertThat(addition.get(15, TimeUnit.SECONDS)).hasStatus(HttpStatus.CREATED);
            // Before the allergy, or refused after it: never a 500 from the database's own check.
            assertThat(confirmed).isIn(HttpStatus.OK.value(), HttpStatus.CONFLICT.value());
        }
        String clinical = body(get(DENTIST, CLINIC_A, clinicalPath(patient)));
        assertThat(JsonPath.<String>read(clinical, "$.allergyStatus")).isEqualTo("ALLERGIES");
        if (confirmed == HttpStatus.OK.value()) {
            // Confirmed first, then cancelled by the allergy: both versions are in the history.
            assertThat(JsonPath.<Object>read(clinical, "$.medicalHistory.noKnownAllergiesConfirmedAt"))
                    .isNull();
            assertThat(clinicalHistory(DENTIST, patient, "$.medicalHistory[*].noKnownAllergiesConfirmedBy"))
                    .containsExactly(DENTIST.toString(), null);
        } else {
            // Refused after the allergy: nothing was confirmed.
            assertThat(JsonPath.<Object>read(clinical, "$.medicalHistory")).isNull();
        }
    }

    // Allergy status

    @Test
    void theAllergyStatusIsUnknownUntilAPractitionerConfirmsIt() {
        String patient = newPatient();
        assertThat(get(DENTIST, CLINIC_A, clinicalPath(patient)))
                .bodyJson()
                .extractingPath("$.allergyStatus")
                .isEqualTo("UNKNOWN");

        MvcTestResult confirmed = confirmNoKnownAllergies(HYGIENIST, patient);

        assertThat(confirmed).hasStatus(HttpStatus.OK);
        assertThat(confirmed)
                .bodyJson()
                .extractingPath("$.noKnownAllergiesConfirmedBy")
                .isEqualTo(HYGIENIST.toString());
        assertThat(confirmed)
                .bodyJson()
                .extractingPath("$.noKnownAllergiesConfirmedAt")
                .isNotNull();
        MvcTestResult clinical = get(DENTIST, CLINIC_A, clinicalPath(patient));
        assertThat(clinical).bodyJson().extractingPath("$.allergyStatus").isEqualTo("NO_KNOWN_ALLERGIES");
        assertThat(clinical).bodyJson().extractingPath("$.allergies").asArray().isEmpty();
    }

    @Test
    void recordingAnAllergyCancelsTheConfirmationAndKeepsItInTheHistory() {
        String patient = newPatient();
        confirmNoKnownAllergies(HYGIENIST, patient);

        addAllergy(DENTIST, CLINIC_A, patient, allergy(SUBSTANCE, "MODERATE", null));

        MvcTestResult clinical = get(DENTIST, CLINIC_A, clinicalPath(patient));
        assertThat(clinical).bodyJson().extractingPath("$.allergyStatus").isEqualTo("ALLERGIES");
        assertThat(clinical)
                .bodyJson()
                .extractingPath("$.medicalHistory.noKnownAllergiesConfirmedAt")
                .isNull();
        assertThat(clinicalHistory(DENTIST, patient, "$.medicalHistory[*].noKnownAllergiesConfirmedBy"))
                .containsExactly(HYGIENIST.toString(), null);
    }

    @Test
    void noKnownAllergiesCannotBeConfirmedWithAllergiesInUse() {
        String patient = newPatient();
        addAllergy(DENTIST, CLINIC_A, patient, allergy(SUBSTANCE, "MILD", null));

        MvcTestResult refused = confirmNoKnownAllergies(DENTIST, patient);

        assertThat(refused).hasStatus(HttpStatus.CONFLICT);
        assertThat(body(refused)).doesNotContain(VALUES);
        assertThat(get(DENTIST, CLINIC_A, clinicalPath(patient)))
                .bodyJson()
                .extractingPath("$.allergyStatus")
                .isEqualTo("ALLERGIES");
    }

    /** Having no allergy recorded any more is not "no known allergies": nobody confirmed it after the last one. */
    @Test
    void withdrawingTheLastAllergyLeavesTheStatusUnknown() {
        String patient = newPatient();
        confirmNoKnownAllergies(DENTIST, patient);
        String allergy = addAllergy(DENTIST, CLINIC_A, patient, allergy(SUBSTANCE, "SEVERE", null));

        assertThat(withdraw(DENTIST, CLINIC_A, patient, allergy, "REFUTED", 0)).hasStatus(HttpStatus.NO_CONTENT);

        assertThat(get(DENTIST, CLINIC_A, clinicalPath(patient)))
                .bodyJson()
                .extractingPath("$.allergyStatus")
                .isEqualTo("UNKNOWN");
    }

    // Allergies

    @Test
    void anAllergyWithoutSeverityHasUnknownSeverity() {
        String patient = newPatient();

        MvcTestResult added =
                send(mvc.post().uri(allergiesPath(patient)), DENTIST, CLINIC_A, allergy(SUBSTANCE, null, null));

        assertThat(added).hasStatus(HttpStatus.CREATED);
        assertThat(added).bodyJson().extractingPath("$.severity").isEqualTo("UNKNOWN");
        assertThat(added).bodyJson().extractingPath("$.substance").isEqualTo(SUBSTANCE);
        assertThat(added.getResponse().getHeader(HttpHeaders.LOCATION))
                .isEqualTo(allergiesPath(patient) + "/" + JsonPath.read(body(added), "$.id"));
    }

    @Test
    void anAllergysSeverityAndNotesChangeButNeverItsSubstance() {
        String patient = newPatient();
        String allergy = addAllergy(DENTIST, CLINIC_A, patient, allergy(SUBSTANCE, "MILD", null));

        MvcTestResult renamed = updateAllergy(
                DENTIST,
                CLINIC_A,
                patient,
                allergy,
                "{\"substance\":\"Otra sustancia\",\"severity\":\"MILD\",\"version\":0}");
        MvcTestResult changed =
                updateAllergy(DENTIST, CLINIC_A, patient, allergy, allergyChange("SEVERE", ALLERGY_NOTES, 0));

        assertThat(renamed).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(body(renamed)).doesNotContain("Otra sustancia");
        assertThat(changed).hasStatus(HttpStatus.OK);
        assertThat(changed).bodyJson().extractingPath("$.substance").isEqualTo(SUBSTANCE);
        assertThat(changed).bodyJson().extractingPath("$.severity").isEqualTo("SEVERE");
        assertThat(changed).bodyJson().extractingPath("$.notes").isEqualTo(ALLERGY_NOTES);
        assertThat(clinicalHistory(DENTIST, patient, "$.allergies[*].substance"))
                .containsExactly(SUBSTANCE, SUBSTANCE);
        assertThat(clinicalHistory(DENTIST, patient, "$.allergies[*].severity")).containsExactly("MILD", "SEVERE");
    }

    /** The correction of a substance: withdrawn as entered in error, and recorded again. */
    @Test
    void anAllergyIsWithdrawnWithItsReasonAndNeverDeleted() throws SQLException {
        String patient = newPatient();
        String allergy = addAllergy(DENTIST, CLINIC_A, patient, allergy("Sustancia mal escrita", "SEVERE", null));

        assertThat(withdraw(DENTIST, CLINIC_A, patient, allergy, "ENTERED_IN_ERROR", 0))
                .hasStatus(HttpStatus.NO_CONTENT);
        String corrected = addAllergy(DENTIST, CLINIC_A, patient, allergy(SUBSTANCE, "SEVERE", null));

        assertThat(get(DENTIST, CLINIC_A, clinicalPath(patient)))
                .bodyJson()
                .extractingPath("$.allergies[*].id")
                .asArray()
                .containsExactly(corrected);
        String history = body(get(DENTIST, CLINIC_A, PATH + "/" + patient + "/clinical/history"));
        assertThat(JsonPath.<List<Object>>read(history, "$.allergies[?(@.allergyId == '" + allergy + "')].change"))
                .containsExactly("CREATED", "WITHDRAWN");
        assertThat(JsonPath.<List<Object>>read(
                        history, "$.allergies[?(@.allergyId == '" + allergy + "')].withdrawalReason"))
                .containsExactly(null, "ENTERED_IN_ERROR");
        // Still stored: soft-deleted, never deleted.
        assertThat(TenancyTestDatabase.storedRow("allergy", CLINIC_A, UUID.fromString(allergy)))
                .isPresent();
        // A withdrawn allergy is no longer withdrawn nor changed.
        assertThat(withdraw(DENTIST, CLINIC_A, patient, allergy, "RESOLVED", 1)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(updateAllergy(DENTIST, CLINIC_A, patient, allergy, allergyChange("MILD", null, 1)))
                .hasStatus(HttpStatus.NOT_FOUND);
    }

    /** The reason is a closed list: no free text, and no position in the list. */
    @ParameterizedTest
    @ValueSource(strings = {"\"Se equivocó al escribirla\"", "0", "\"0\"", "null"})
    void aWithdrawalNeedsAReasonOfTheList(String reason) {
        String patient = newPatient();
        String allergy = addAllergy(DENTIST, CLINIC_A, patient, allergy(SUBSTANCE, "SEVERE", null));

        MvcTestResult refused = send(
                mvc.post().uri(allergiesPath(patient) + "/" + allergy + "/withdrawal"),
                DENTIST,
                CLINIC_A,
                "{\"reason\":" + reason + ",\"version\":0}");

        assertThat(refused).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(body(refused)).doesNotContain("Se equivocó");
        assertThat(get(DENTIST, CLINIC_A, clinicalPath(patient)))
                .bodyJson()
                .extractingPath("$.allergies")
                .asArray()
                .hasSize(1);
    }

    @Test
    void anAllergyIsChangedOnlyThroughItsOwnPatient() {
        String patient = newPatient();
        String other = newPatient();
        String allergy = addAllergy(DENTIST, CLINIC_A, patient, allergy(SUBSTANCE, "SEVERE", null));

        assertThat(updateAllergy(DENTIST, CLINIC_A, other, allergy, allergyChange("MILD", null, 0)))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(withdraw(DENTIST, CLINIC_A, other, allergy, "RESOLVED", 0)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(clinicalHistory(DENTIST, patient, "$.allergies[*].version")).containsExactly(0);
    }

    @Test
    void aSoftDeletedPatientsClinicalDataIsNotChanged() {
        String patient = newPatient();
        asClinic(CLINIC_A, () -> {
            Patient stored = patients.findById(UUID.fromString(patient)).orElseThrow();
            stored.deactivate(Instant.now());
            statusChanges.save(PatientStatusChange.deactivation(
                    stored.getId(), PatientDeactivationReason.DUPLICATE, stored.getVersion() + 1));
            return patients.save(stored);
        });

        assertThat(saveHistory(DENTIST, CLINIC_A, patient, history(CONDITIONS, null, null)))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(addAllergy(DENTIST, CLINIC_A, patient)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(confirmNoKnownAllergies(DENTIST, patient)).hasStatus(HttpStatus.NOT_FOUND);
    }

    // Roles

    /** {@code ADMIN_CLINICA}, {@code RECEPCION} and {@code FACTURACION} alone: no route reads or changes anything. */
    @ParameterizedTest
    @ValueSource(strings = {"ADMIN_CLINICA", "RECEPCION", "FACTURACION"})
    void rolesWithoutClinicalAccessGetNothing(String role) throws SQLException {
        UUID user = WITHOUT_ACCESS.get(role);
        String patient = newPatient();
        saveHistory(DENTIST, CLINIC_A, patient, history(CONDITIONS, MEDICATIONS, null));
        String allergy = addAllergy(DENTIST, CLINIC_A, patient, allergy(SUBSTANCE, "SEVERE", ALLERGY_NOTES));

        List<MvcTestResult> attempts = List.of(
                get(user, CLINIC_A, clinicalPath(patient)),
                get(user, CLINIC_A, PATH + "/" + patient + "/clinical/history"),
                saveHistory(user, CLINIC_A, patient, history("Cambio", null, 0L)),
                confirmNoKnownAllergies(user, patient),
                addAllergy(user, CLINIC_A, patient),
                updateAllergy(user, CLINIC_A, patient, allergy, allergyChange("MILD", null, 0)),
                withdraw(user, CLINIC_A, patient, allergy, "RESOLVED", 0));

        assertThat(attempts).allSatisfy(attempt -> {
            assertForbidden(attempt);
            assertThat(body(attempt)).doesNotContain(VALUES);
        });
        assertThat(clinicalHistory(DENTIST, patient, "$.medicalHistory[*].version"))
                .containsExactly(0);
        assertThat(clinicalHistory(DENTIST, patient, "$.allergies[*].version")).containsExactly(0);
        assertThat(AuditLogDatabase.entries(CLINIC_A, UUID.fromString(patient)))
                .extracting(StoredEntry::entityType, StoredEntry::outcome, StoredEntry::actorId)
                .contains(tuple("PATIENT_CLINICAL", "DENIED", user), tuple("PATIENT_CLINICAL_HISTORY", "DENIED", user));
    }

    /** A clinic's administrator who is also its dentist works through {@code ODONTOLOGO} (M02-T13). */
    @Test
    void anAdministratorWhoIsAlsoADentistReadsAndChangesClinicalData() {
        String patient = newPatient();

        assertThat(saveHistory(OWNER_DENTIST, CLINIC_A, patient, history(CONDITIONS, null, null)))
                .hasStatus(HttpStatus.OK);
        assertThat(addAllergy(OWNER_DENTIST, CLINIC_A, patient)).hasStatus(HttpStatus.CREATED);
        assertThat(get(OWNER_DENTIST, CLINIC_A, clinicalPath(patient))).hasStatus(HttpStatus.OK);
    }

    // Clinics

    @Test
    void anotherClinicsPatientIsNotFoundByAnyRoute() {
        String patient = newPatient();
        String allergy = addAllergy(DENTIST, CLINIC_A, patient, allergy(SUBSTANCE, "SEVERE", null));
        saveHistory(DENTIST, CLINIC_A, patient, history(CONDITIONS, null, null));

        List<MvcTestResult> fromB = List.of(
                get(DENTIST_B, CLINIC_B, clinicalPath(patient)),
                get(DENTIST_B, CLINIC_B, PATH + "/" + patient + "/clinical/history"),
                saveHistory(DENTIST_B, CLINIC_B, patient, history("Cambio", null, 0L)),
                confirmNoKnownAllergies(DENTIST_B, CLINIC_B, patient),
                addAllergy(DENTIST_B, CLINIC_B, patient),
                updateAllergy(DENTIST_B, CLINIC_B, patient, allergy, allergyChange("MILD", null, 0)),
                withdraw(DENTIST_B, CLINIC_B, patient, allergy, "RESOLVED", 0));

        assertThat(fromB).allSatisfy(attempt -> {
            assertThat(attempt).hasStatus(HttpStatus.NOT_FOUND);
            assertThat(body(attempt)).doesNotContain(VALUES);
        });
        // Not a member of clinic A: the clinic header alone opens nothing.
        assertForbidden(get(DENTIST_B, CLINIC_A, clinicalPath(patient)));
        assertThat(clinicalHistory(DENTIST, patient, "$.allergies[*].version")).containsExactly(0);
        assertThat(clinicalHistory(DENTIST, patient, "$.medicalHistory[*].version"))
                .containsExactly(0);
    }

    // Audit

    @Test
    void readsAndChangesAreAudited() throws SQLException {
        String patient = newPatient();
        String history =
                JsonPath.read(body(saveHistory(DENTIST, CLINIC_A, patient, history(CONDITIONS, null, null))), "$.id");
        String allergy = addAllergy(DENTIST, CLINIC_A, patient, allergy(SUBSTANCE, "SEVERE", null));
        updateAllergy(HYGIENIST, CLINIC_A, patient, allergy, allergyChange("MILD", null, 0));
        withdraw(HYGIENIST, CLINIC_A, patient, allergy, "RESOLVED", 1);

        get(DENTIST, CLINIC_A, clinicalPath(patient));
        get(HYGIENIST, CLINIC_A, PATH + "/" + patient + "/clinical/history");

        assertThat(AuditLogDatabase.entries(CLINIC_A, UUID.fromString(patient)))
                .extracting(StoredEntry::action, StoredEntry::entityType, StoredEntry::outcome, StoredEntry::actorId)
                .contains(
                        tuple("READ", "PATIENT_CLINICAL", "SUCCESS", DENTIST),
                        tuple("READ", "PATIENT_CLINICAL_HISTORY", "SUCCESS", HYGIENIST));
        assertThat(AuditLogDatabase.entries(CLINIC_A, UUID.fromString(history)))
                .extracting(StoredEntry::action, StoredEntry::entityType, StoredEntry::actorId)
                .containsExactly(tuple("CREATE", "MEDICAL_HISTORY", DENTIST));
        List<StoredEntry> allergyEntries = AuditLogDatabase.entries(CLINIC_A, UUID.fromString(allergy));
        assertThat(allergyEntries)
                .extracting(StoredEntry::action, StoredEntry::entityType, StoredEntry::actorId)
                .containsExactly(
                        tuple("CREATE", "ALLERGY", DENTIST),
                        tuple("UPDATE", "ALLERGY", HYGIENIST),
                        tuple("UPDATE", "ALLERGY", HYGIENIST));
        assertThat(allergyEntries)
                .allSatisfy(entry -> assertThat(String.valueOf(entry.details())).doesNotContain(VALUES));
    }

    // Logs and errors

    /** Changes, reads, conflicts and validation errors never put a clinical value in the log nor in a response. */
    @Test
    void clinicalValuesNeverReachTheLogNorAnError(CapturedOutput output) {
        String patient = newPatient();
        saveHistory(DENTIST, CLINIC_A, patient, history(CONDITIONS, MEDICATIONS, null));
        String allergy = addAllergy(DENTIST, CLINIC_A, patient, allergy(SUBSTANCE, "SEVERE", ALLERGY_NOTES));
        get(DENTIST, CLINIC_A, clinicalPath(patient));
        get(DENTIST, CLINIC_A, PATH + "/" + patient + "/clinical/history");

        String tooLong = SUBSTANCE + "x".repeat(300);
        List<MvcTestResult> errors = List.of(
                send(mvc.post().uri(allergiesPath(patient)), DENTIST, CLINIC_A, allergy(tooLong, "SEVERE", null)),
                send(
                        mvc.post().uri(allergiesPath(patient)),
                        DENTIST,
                        CLINIC_A,
                        allergy(SUBSTANCE + "\\u0000", null, null)),
                saveHistory(DENTIST, CLINIC_A, patient, history(CONDITIONS + "\\u0007", MEDICATIONS, 0L)),
                saveHistory(DENTIST, CLINIC_A, patient, history(CONDITIONS, MEDICATIONS, 7L)),
                updateAllergy(
                        DENTIST, CLINIC_A, patient, allergy, "{\"substance\":\"" + SUBSTANCE + "\",\"version\":0}"),
                confirmNoKnownAllergies(DENTIST, patient));

        assertThat(errors).allSatisfy(error -> {
            assertThat(error.getResponse().getStatus()).isBetween(400, 499);
            assertThat(body(error)).doesNotContain(VALUES);
        });
        assertThat(output.getAll()).doesNotContain(VALUES);
    }

    // Requests

    /** A new invented patient of clinic A, admitted by its receptionist. */
    private String newPatient() {
        return idOf(send(
                mvc.post().uri(PATH), RECEPTIONIST, CLINIC_A, "{\"givenName\":\"Ana\",\"familyName\":\"Prueba\"}"));
    }

    private MvcTestResult saveHistory(UUID user, UUID clinic, String patient, String body) {
        return send(mvc.put().uri(PATH + "/" + patient + "/medical-history"), user, clinic, body);
    }

    private MvcTestResult confirmNoKnownAllergies(UUID user, String patient) {
        return confirmNoKnownAllergies(user, CLINIC_A, patient);
    }

    private MvcTestResult confirmNoKnownAllergies(UUID user, UUID clinic, String patient) {
        return send(mvc.post().uri(PATH + "/" + patient + "/medical-history/no-known-allergies"), user, clinic, "");
    }

    /** Adds an allergy and returns its id. */
    private String addAllergy(UUID user, UUID clinic, String patient, String body) {
        return idOf(send(mvc.post().uri(allergiesPath(patient)), user, clinic, body));
    }

    /** Tries to add an invented allergy. */
    private MvcTestResult addAllergy(UUID user, UUID clinic, String patient) {
        return send(mvc.post().uri(allergiesPath(patient)), user, clinic, allergy(SUBSTANCE, "SEVERE", null));
    }

    private MvcTestResult updateAllergy(UUID user, UUID clinic, String patient, String allergy, String body) {
        return send(mvc.put().uri(allergiesPath(patient) + "/" + allergy), user, clinic, body);
    }

    private MvcTestResult withdraw(
            UUID user, UUID clinic, String patient, String allergy, String reason, long version) {
        return send(
                mvc.post().uri(allergiesPath(patient) + "/" + allergy + "/withdrawal"),
                user,
                clinic,
                "{\"reason\":\"" + reason + "\",\"version\":" + version + "}");
    }

    private List<Object> clinicalHistory(UUID user, String patient, String path) {
        MvcTestResult history = get(user, CLINIC_A, PATH + "/" + patient + "/clinical/history");
        assertThat(history).hasStatus(HttpStatus.OK);
        return JsonPath.read(body(history), path);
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
        MockMvcTester.MockMvcRequestBuilder withHeaders = request.header(
                        HttpHeaders.AUTHORIZATION, TestTokens.token(user).bearer())
                .header(ApiSecurity.CLINIC_HEADER, clinic.toString());
        if (!body.isEmpty()) {
            withHeaders = withHeaders.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return withHeaders.exchange();
    }

    private static String clinicalPath(String patient) {
        return PATH + "/" + patient + "/clinical";
    }

    private static String allergiesPath(String patient) {
        return PATH + "/" + patient + "/allergies";
    }

    private static String history(String conditions, String medications, Long version) {
        return "{\"conditions\":" + json(conditions) + ",\"medications\":" + json(medications) + ",\"version\":"
                + version + "}";
    }

    private static String allergy(String substance, String severity, String notes) {
        return "{\"substance\":" + json(substance) + ",\"severity\":" + json(severity) + ",\"notes\":" + json(notes)
                + "}";
    }

    private static String allergyChange(String severity, String notes, long version) {
        return "{\"severity\":" + json(severity) + ",\"notes\":" + json(notes) + ",\"version\":" + version + "}";
    }

    /** {@code value} as a JSON string, escapes already written in it kept; {@code null} as is. */
    private static String json(String value) {
        return value == null ? "null" : "\"" + value + "\"";
    }

    private static String idOf(MvcTestResult created) {
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return JsonPath.read(body(created), "$.id");
    }

    private static String body(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    // Concurrency

    private <T> T asClinic(UUID clinic, Supplier<T> work) {
        return TenantContext.callAs(clinic, () -> transaction.execute(status -> work.get()));
    }

    /** Runs both at the same time, once both are ready to start. */
    private static List<MvcTestResult> concurrently(Supplier<MvcTestResult> first, Supplier<MvcTestResult> second)
            throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<MvcTestResult> one = executor.submit(() -> {
                start.await();
                return first.get();
            });
            Future<MvcTestResult> two = executor.submit(() -> {
                start.await();
                return second.get();
            });
            start.countDown();
            return List.of(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS));
        }
    }

    /** Waits, polling {@code pg_locks}, until {@code count} transactions wait for a row another one holds. */
    private static void awaitWaitingForLocks(int count) throws Exception {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
        while (waitingForLocks() < count) {
            if (Instant.now().isAfter(deadline)) {
                throw new AssertionError("The requests never waited for the patient's lock");
            }
            Thread.sleep(20);
        }
    }

    private static long waitingForLocks() throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT count(*) FROM pg_locks WHERE NOT granted AND locktype IN ('transactionid', 'tuple')");
                ResultSet waiting = statement.executeQuery()) {
            waiting.next();
            return waiting.getLong(1);
        }
    }
}
