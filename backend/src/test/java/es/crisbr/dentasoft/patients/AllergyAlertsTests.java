package es.crisbr.dentasoft.patients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

import es.crisbr.dentasoft.IntegrationTest;
import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.WithJwtUser;
import es.crisbr.dentasoft.audit.AuditLogDatabase;
import es.crisbr.dentasoft.audit.AuditLogDatabase.StoredEntry;
import es.crisbr.dentasoft.patients.AllergyAlert.AlertedAllergy;
import es.crisbr.dentasoft.patients.persistence.Allergy;
import es.crisbr.dentasoft.patients.persistence.ClinicalChange;
import es.crisbr.dentasoft.patients.persistence.ClinicalHistoryRecorder;
import es.crisbr.dentasoft.patients.persistence.MedicalHistory;
import es.crisbr.dentasoft.patients.persistence.Patient;
import es.crisbr.dentasoft.patients.persistence.PatientRepository;
import es.crisbr.dentasoft.tenancy.TenancyTestDatabase;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.lang.reflect.RecordComponent;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;

/**
 * {@link AllergyAlerts} as the other modules call it (M04-T03): the allergy status and the allergies to warn about,
 * severe ones and those of unknown severity, never the notes; only for clinical roles, and every call audited.
 *
 * <p>Every value is invented.
 */
@IntegrationTest
@WithJwtUser(roles = "ODONTOLOGO")
class AllergyAlertsTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final String NOTES = "Reacción inventada Axolote";

    @Autowired
    private AllergyAlerts alerts;

    @Autowired
    private PatientRepository patients;

    @Autowired
    private ClinicalHistoryRecorder recorder;

    @Autowired
    private TransactionTemplate transaction;

    @BeforeEach
    void createClinics() throws SQLException {
        TenancyTestDatabase.insertClinic(TestData.CLINIC_A, "ACTIVE");
        TenancyTestDatabase.insertClinic(TestData.CLINIC_B, "ACTIVE");
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(
                List.of("allergy_version", "medical_history_version", "allergy", "medical_history", "patient"));
    }

    @Test
    void theAlertHasTheSevereAllergiesAndThoseOfUnknownSeverity() {
        UUID patient = patient(CLINIC_A, 0);
        UUID severe = allergy(patient, "Sustancia grave", AllergySeverity.SEVERE);
        allergy(patient, "Sustancia leve", AllergySeverity.MILD);
        allergy(patient, "Sustancia moderada", AllergySeverity.MODERATE);
        UUID unknown = allergy(patient, "Sustancia sin gravedad", AllergySeverity.UNKNOWN);
        withdrawn(patient, "Sustancia retirada", AllergySeverity.SEVERE);

        AllergyAlert alert = TenantContext.callAs(CLINIC_A, () -> alerts.forPatient(patient));

        assertThat(alert.patientId()).isEqualTo(patient);
        assertThat(alert.allergyStatus()).isEqualTo(AllergyStatus.ALLERGIES);
        assertThat(alert.allergies())
                .extracting(AlertedAllergy::allergyId, AlertedAllergy::substance, AlertedAllergy::severity)
                .containsExactly(
                        tuple(severe, "Sustancia grave", AllergySeverity.SEVERE),
                        tuple(unknown, "Sustancia sin gravedad", AllergySeverity.UNKNOWN));
        assertThat(alert.toString()).doesNotContain("Sustancia", NOTES);
    }

    /** Exactly these fields: the notes, the history and the milder allergies never reach another module. */
    @Test
    void anAlertedAllergyCarriesNoNotes() {
        assertThat(Arrays.stream(AlertedAllergy.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("allergyId", "substance", "severity");
        assertThat(Arrays.stream(AllergyAlert.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("patientId", "allergyStatus", "allergies");
    }

    @Test
    void theAlertSaysWhetherAnybodyConfirmedTheAllergies() {
        UUID unknown = patient(CLINIC_A, 0);
        UUID confirmed = patient(CLINIC_A, 1);
        asClinic(CLINIC_A, () -> {
            MedicalHistory history = new MedicalHistory(confirmed);
            history.confirmNoKnownAllergies(Instant.now(), UUID.fromString(WithJwtUser.DEFAULT_SUB));
            return recorder.record(history, ClinicalChange.CREATED);
        });

        assertThat(TenantContext.callAs(CLINIC_A, () -> alerts.forPatient(unknown)))
                .extracting(
                        AllergyAlert::allergyStatus, alert -> alert.allergies().isEmpty())
                .containsExactly(AllergyStatus.UNKNOWN, true);
        assertThat(TenantContext.callAs(CLINIC_A, () -> alerts.forPatient(confirmed)))
                .extracting(
                        AllergyAlert::allergyStatus, alert -> alert.allergies().isEmpty())
                .containsExactly(AllergyStatus.NO_KNOWN_ALLERGIES, true);
    }

    @Test
    void everyAlertIsAudited() throws SQLException {
        UUID patient = patient(CLINIC_A, 0);

        TenantContext.callAs(CLINIC_A, () -> alerts.forPatient(patient));

        assertThat(alertEntries(patient))
                .extracting(StoredEntry::action, StoredEntry::outcome, StoredEntry::actorId)
                .containsExactly(tuple("READ", "SUCCESS", UUID.fromString(WithJwtUser.DEFAULT_SUB)));
    }

    @Test
    @WithJwtUser(roles = "HIGIENISTA")
    void aHygienistGetsTheAlert() {
        UUID patient = patient(CLINIC_A, 0);
        allergy(patient, "Sustancia grave", AllergySeverity.SEVERE);

        assertThat(TenantContext.callAs(CLINIC_A, () -> alerts.forPatient(patient))
                        .allergies())
                .hasSize(1);
    }

    @Test
    @WithJwtUser(roles = "ADMIN_CLINICA")
    void anAdministratorAloneGetsNoAlert() throws SQLException {
        assertDenied();
    }

    @Test
    @WithJwtUser(roles = "RECEPCION")
    void aReceptionistGetsNoAlert() throws SQLException {
        assertDenied();
    }

    @Test
    @WithJwtUser(roles = "FACTURACION")
    void billingGetsNoAlert() throws SQLException {
        assertDenied();
    }

    @Test
    void anotherClinicsPatientIsNotFound() {
        UUID inB = patient(CLINIC_B, 0);
        allergy(CLINIC_B, inB, "Sustancia grave", AllergySeverity.SEVERE);

        assertThatThrownBy(() -> TenantContext.callAs(CLINIC_A, () -> alerts.forPatient(inB)))
                .isInstanceOfSatisfying(
                        ErrorResponseException.class,
                        notFound -> assertThat(notFound.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    private void assertDenied() throws SQLException {
        UUID patient = patient(CLINIC_A, 0);
        allergy(patient, "Sustancia grave", AllergySeverity.SEVERE);

        assertThatThrownBy(() -> TenantContext.callAs(CLINIC_A, () -> alerts.forPatient(patient)))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageNotContaining("Sustancia");
        assertThat(alertEntries(patient))
                .extracting(StoredEntry::action, StoredEntry::outcome)
                .containsExactly(tuple("READ", "DENIED"));
    }

    /** The patient's entries about allergy alerts: their admission is in the log too. */
    private static List<StoredEntry> alertEntries(UUID patient) throws SQLException {
        return AuditLogDatabase.entries(CLINIC_A, patient).stream()
                .filter(entry -> entry.entityType().equals("ALLERGY_ALERT"))
                .toList();
    }

    private UUID patient(UUID clinic, int n) {
        TestData.Person person = TestData.person(n);
        return asClinic(clinic, () -> patients.save(new Patient(n + 1, person.givenName(), person.familyName())))
                .getId();
    }

    private UUID allergy(UUID patient, String substance, AllergySeverity severity) {
        return allergy(CLINIC_A, patient, substance, severity);
    }

    private UUID allergy(UUID clinic, UUID patient, String substance, AllergySeverity severity) {
        return asClinic(clinic, () -> {
                    Allergy allergy = new Allergy(patient, substance, severity);
                    allergy.setNotes(NOTES);
                    return recorder.record(allergy, ClinicalChange.CREATED, null);
                })
                .getId();
    }

    private void withdrawn(UUID patient, String substance, AllergySeverity severity) {
        asClinic(CLINIC_A, () -> {
            Allergy allergy = recorder.record(new Allergy(patient, substance, severity), ClinicalChange.CREATED, null);
            allergy.markDeleted(Instant.now());
            return recorder.record(allergy, ClinicalChange.WITHDRAWN, AllergyWithdrawalReason.RESOLVED);
        });
    }

    private <T> T asClinic(UUID clinic, Supplier<T> work) {
        return TenantContext.callAs(clinic, () -> transaction.execute(status -> work.get()));
    }
}
