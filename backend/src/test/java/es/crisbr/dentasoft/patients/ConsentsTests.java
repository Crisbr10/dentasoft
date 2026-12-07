package es.crisbr.dentasoft.patients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

import es.crisbr.dentasoft.IntegrationTest;
import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.TestPostgresConfiguration;
import es.crisbr.dentasoft.WithJwtUser;
import es.crisbr.dentasoft.audit.AuditLogDatabase;
import es.crisbr.dentasoft.audit.AuditLogDatabase.StoredEntry;
import es.crisbr.dentasoft.patients.ContactPermission.Reason;
import es.crisbr.dentasoft.patients.internal.ConsentPurposes;
import es.crisbr.dentasoft.patients.internal.ConsentPurposes.PurposeDetails;
import es.crisbr.dentasoft.patients.internal.Consents;
import es.crisbr.dentasoft.patients.internal.Consents.ConsentRecordDetails;
import es.crisbr.dentasoft.patients.internal.Consents.ConsentStatus;
import es.crisbr.dentasoft.patients.internal.Consents.ConsentTextDetails;
import es.crisbr.dentasoft.patients.internal.Consents.GrantData;
import es.crisbr.dentasoft.patients.internal.Consents.RevocationData;
import es.crisbr.dentasoft.patients.internal.Patients;
import es.crisbr.dentasoft.patients.persistence.ConsentPurposeSettingRepository;
import es.crisbr.dentasoft.patients.persistence.ConsentText;
import es.crisbr.dentasoft.patients.persistence.ConsentTextRepository;
import es.crisbr.dentasoft.patients.persistence.Patient;
import es.crisbr.dentasoft.patients.persistence.PatientContact;
import es.crisbr.dentasoft.patients.persistence.PatientContactRepository;
import es.crisbr.dentasoft.patients.persistence.PatientRepository;
import es.crisbr.dentasoft.tenancy.TenancyTestDatabase;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;

/**
 * The consents to contact patients (M04-T04, ADR 0028): "no" unless the last record is a grant, a revocation that
 * counts at once, a history that only grows, the evidence of each record, minors and who may record what.
 *
 * <p>Every value is invented.
 */
@IntegrationTest
@WithJwtUser(roles = "RECEPCION")
class ConsentsTests {

    private static final UUID CLINIC_A = TestData.CLINIC_A.id();
    private static final UUID CLINIC_B = TestData.CLINIC_B.id();
    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final LocalDate ADULT = LocalDate.of(1980, 1, 1);

    @Autowired
    private Consents consents;

    @Autowired
    private ContactConsents contactConsents;

    @Autowired
    private ConsentPurposes purposes;

    @Autowired
    private ConsentPurposeSettingRepository purposeSettings;

    @Autowired
    private PatientRepository patients;

    @Autowired
    private Patients patientRecords;

    @Autowired
    private PatientContactRepository contacts;

    @Autowired
    private ConsentTextRepository texts;

    @Autowired
    private TransactionTemplate transaction;

    private UUID remindersText;
    private UUID marketingText;

    @BeforeEach
    void createClinicsAndTexts() throws SQLException {
        TenancyTestDatabase.insertClinic(TestData.CLINIC_A, "ACTIVE");
        TenancyTestDatabase.insertClinic(TestData.CLINIC_B, "ACTIVE");
        remindersText = publish(CLINIC_A, ContactPurpose.APPOINTMENT_REMINDERS);
        marketingText = publish(CLINIC_A, ContactPurpose.MARKETING);
    }

    @AfterEach
    void deleteData() throws SQLException {
        TenancyTestDatabase.deleteClinicsAnd(List.of(
                "consent_record",
                "consent_text",
                "consent_purpose_setting",
                "patient_contact",
                "patient_status_change",
                "patient"));
    }

    @Test
    void withoutAnyRecordTheAnswerIsNo() {
        UUID patient = patient(CLINIC_A, 0, ADULT);

        for (ContactPurpose purpose : ContactPurpose.values()) {
            for (ContactChannel channel : ContactChannel.values()) {
                ContactPermission permission = check(patient, purpose, channel);
                assertThat(permission.allowed()).isFalse();
                assertThat(permission.reason()).isEqualTo(Reason.NO_CONSENT);
            }
        }
        assertThat(inClinic(CLINIC_A, () -> consents.getConsents(patient)).consents())
                .hasSize(ContactPurpose.values().length * ContactChannel.values().length)
                .allSatisfy(status -> {
                    assertThat(status.allowed()).isFalse();
                    assertThat(status.current()).isNull();
                });
    }

    @Test
    void aGrantAllowsOnlyItsPurposeAndChannel() {
        UUID patient = patient(CLINIC_A, 0, ADULT);

        grant(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.WHATSAPP, remindersText, null);

        assertThat(check(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.WHATSAPP))
                .extracting(ContactPermission::allowed, ContactPermission::reason)
                .containsExactly(true, Reason.GRANTED);
        assertThat(check(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL)
                        .reason())
                .isEqualTo(Reason.NO_CONSENT);
        assertThat(check(patient, ContactPurpose.MARKETING, ContactChannel.WHATSAPP)
                        .reason())
                .isEqualTo(Reason.NO_CONSENT);
    }

    @Test
    void aRevocationCountsAtOnceAndOnlyForItsChannel() {
        UUID patient = patient(CLINIC_A, 0, ADULT);
        grant(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.WHATSAPP, remindersText, null);
        grant(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL, remindersText, null);

        revoke(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.WHATSAPP, null);

        assertThat(check(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.WHATSAPP))
                .extracting(ContactPermission::allowed, ContactPermission::reason)
                .containsExactly(false, Reason.REVOKED);
        assertThat(check(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL)
                        .allowed())
                .isTrue();
    }

    @Test
    void aRevocationNeedsNoPreviousGrant() {
        UUID patient = patient(CLINIC_A, 0, ADULT);

        revoke(patient, ContactPurpose.MARKETING, ContactChannel.SMS, null);

        assertThat(check(patient, ContactPurpose.MARKETING, ContactChannel.SMS).reason())
                .isEqualTo(Reason.REVOKED);
    }

    @Test
    void theHistoryKeepsEveryGrantAndRevocationInOrder() {
        UUID patient = patient(CLINIC_A, 0, ADULT);
        UUID first = grant(patient, ContactPurpose.MARKETING, ContactChannel.EMAIL, marketingText, null)
                .id();
        UUID second = revoke(patient, ContactPurpose.MARKETING, ContactChannel.EMAIL, null)
                .id();
        UUID third = grant(patient, ContactPurpose.MARKETING, ContactChannel.EMAIL, marketingText, null)
                .id();

        assertThat(inClinic(CLINIC_A, () -> consents.getHistory(patient)))
                .extracting(ConsentRecordDetails::id, ConsentRecordDetails::action)
                .containsExactly(
                        tuple(first, ConsentAction.GRANTED),
                        tuple(second, ConsentAction.REVOKED),
                        tuple(third, ConsentAction.GRANTED));
        ConsentStatus current = inClinic(CLINIC_A, () -> consents.getConsents(patient)).consents().stream()
                .filter(status ->
                        status.purpose() == ContactPurpose.MARKETING && status.channel() == ContactChannel.EMAIL)
                .findFirst()
                .orElseThrow();
        assertThat(current.allowed()).isTrue();
        assertThat(current.current())
                .isNotNull()
                .extracting(ConsentRecordDetails::id)
                .isEqualTo(third);
    }

    @Test
    void eachRecordKeepsItsEvidence() {
        UUID patient = patient(CLINIC_A, 0, ADULT);
        Instant before = Instant.now();

        ConsentRecordDetails grant = inClinic(
                CLINIC_A,
                () -> consents.grant(
                        patient,
                        new GrantData(
                                ContactPurpose.SERVICE_NOTICES,
                                ContactChannel.SMS,
                                ConsentMethod.PAPER,
                                publishText(ContactPurpose.SERVICE_NOTICES),
                                null)));

        assertThat(grant.obtainedVia()).isEqualTo(ConsentMethod.PAPER);
        assertThat(grant.consentTextId()).isNotNull();
        assertThat(grant.recordedBy()).isEqualTo(UUID.fromString(WithJwtUser.DEFAULT_SUB));
        assertThat(grant.recordedAt()).isAfterOrEqualTo(before.minusSeconds(1));
        assertThat(grant.evidenceDocumentId()).isNull();
    }

    @Test
    void aGrantNeedsATextOfTheSameClinicAndPurpose() {
        UUID patient = patient(CLINIC_A, 0, ADULT);
        UUID otherClinicsText = publish(CLINIC_B, ContactPurpose.APPOINTMENT_REMINDERS);

        assertRefused(
                () -> grant(
                        patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL, otherClinicsText, null),
                HttpStatus.BAD_REQUEST);
        assertRefused(
                () -> grant(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL, marketingText, null),
                HttpStatus.BAD_REQUEST);
        assertThat(inClinic(CLINIC_A, () -> consents.getHistory(patient))).isEmpty();
    }

    @Test
    void withoutADateOfBirthNothingIsGranted() {
        UUID patient = patient(CLINIC_A, 0, null);

        assertRefused(
                () -> grant(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL, remindersText, null),
                HttpStatus.CONFLICT);
        assertThat(inClinic(CLINIC_A, () -> consents.getHistory(patient))).isEmpty();
    }

    @Test
    void aMinorUnder14ConsentsThroughAGuardian() {
        LocalDate today = LocalDate.now(MADRID);
        UUID minor = patient(CLINIC_A, 0, today.minusYears(14).plusDays(1));
        UUID guardian = contact(minor, PatientContactKind.GUARDIAN);

        assertRefused(
                () -> grant(minor, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL, remindersText, null),
                HttpStatus.CONFLICT);

        ConsentRecordDetails grant =
                grant(minor, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL, remindersText, guardian);

        assertThat(grant.representativeContactId()).isEqualTo(guardian);
        assertThat(check(minor, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL)
                        .allowed())
                .isTrue();
    }

    @Test
    void aPatientWho14TodayConsentsOnTheirOwn() {
        UUID patient = patient(CLINIC_A, 0, LocalDate.now(MADRID).minusYears(14));

        grant(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL, remindersText, null);

        assertThat(check(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL)
                        .allowed())
                .isTrue();
    }

    @Test
    void theRepresentativeIsAGuardianInUseOfTheSamePatient() {
        UUID minor = patient(CLINIC_A, 0, LocalDate.now(MADRID).minusYears(5));
        UUID relative = contact(minor, PatientContactKind.FAMILY);
        UUID otherPatientsGuardian = contact(patient(CLINIC_A, 1, ADULT), PatientContactKind.GUARDIAN);
        UUID formerGuardian = contact(minor, PatientContactKind.GUARDIAN);
        asClinic(CLINIC_A, () -> {
            PatientContact contact = contacts.findById(formerGuardian).orElseThrow();
            contact.markDeleted(Instant.now());
            return contacts.save(contact);
        });

        for (UUID representative : List.of(relative, otherPatientsGuardian, formerGuardian, UUID.randomUUID())) {
            assertRefused(
                    () -> grant(
                            minor,
                            ContactPurpose.APPOINTMENT_REMINDERS,
                            ContactChannel.EMAIL,
                            remindersText,
                            representative),
                    HttpStatus.BAD_REQUEST);
        }
        assertThat(inClinic(CLINIC_A, () -> consents.getHistory(minor))).isEmpty();
    }

    @Test
    void aRevocationsRepresentativeIsAGuardianOfThePatientToo() {
        UUID minor = patient(CLINIC_A, 0, LocalDate.now(MADRID).minusYears(5));
        UUID relative = contact(minor, PatientContactKind.FAMILY);

        assertRefused(
                () -> revoke(minor, ContactPurpose.MARKETING, ContactChannel.EMAIL, relative), HttpStatus.BAD_REQUEST);
        assertThat(inClinic(CLINIC_A, () -> consents.getHistory(minor))).isEmpty();
    }

    @Test
    void aMinorsRevocationNeedsNoRepresentative() {
        UUID minor = patient(CLINIC_A, 0, LocalDate.now(MADRID).minusYears(5));

        revoke(minor, ContactPurpose.MARKETING, ContactChannel.WHATSAPP, null);

        assertThat(check(minor, ContactPurpose.MARKETING, ContactChannel.WHATSAPP)
                        .reason())
                .isEqualTo(Reason.REVOKED);
    }

    @Test
    void aSoftDeletedPatientIsNeverContactedNorChanged() {
        UUID patient = patient(CLINIC_A, 0, ADULT);
        grant(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL, remindersText, null);
        deactivate(patient);

        assertThat(check(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL))
                .extracting(ContactPermission::allowed, ContactPermission::reason)
                .containsExactly(false, Reason.PATIENT_INACTIVE);
        assertRefused(
                () -> grant(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.SMS, remindersText, null),
                HttpStatus.NOT_FOUND);
        assertRefused(
                () -> revoke(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL, null),
                HttpStatus.NOT_FOUND);
        assertRefused(() -> inClinic(CLINIC_A, () -> consents.getConsents(patient)), HttpStatus.NOT_FOUND);
        assertRefused(() -> inClinic(CLINIC_A, () -> consents.getHistory(patient)), HttpStatus.NOT_FOUND);
    }

    /**
     * The real flow (M04-T05): a deactivated patient is never contacted, whatever they consented to, and a reactivated
     * one is contacted again as before, as a deactivation changes no consent.
     */
    @Test
    @WithJwtUser(roles = {"RECEPCION", "ADMIN_CLINICA"})
    void aReactivatedPatientsConsentsCountAgain() {
        UUID patient = patient(CLINIC_A, 0, ADULT);
        grant(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL, remindersText, null);
        revoke(patient, ContactPurpose.MARKETING, ContactChannel.SMS, null);
        List<ConsentRecordDetails> before = inClinic(CLINIC_A, () -> consents.getHistory(patient));

        deactivate(patient);
        assertThat(check(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL)
                        .reason())
                .isEqualTo(Reason.PATIENT_INACTIVE);
        assertThat(check(patient, ContactPurpose.MARKETING, ContactChannel.SMS).reason())
                .isEqualTo(Reason.PATIENT_INACTIVE);
        inClinic(CLINIC_A, () -> patientRecords.reactivate(patient, PatientReactivationReason.PATIENT_RETURNED));

        assertThat(check(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL))
                .extracting(ContactPermission::allowed, ContactPermission::reason)
                .containsExactly(true, Reason.GRANTED);
        assertThat(check(patient, ContactPurpose.MARKETING, ContactChannel.SMS).reason())
                .isEqualTo(Reason.REVOKED);
        assertThat(inClinic(CLINIC_A, () -> consents.getHistory(patient))).isEqualTo(before);
    }

    @Test
    void anotherClinicsPatientIsNotFound() {
        UUID inB = patient(CLINIC_B, 0, ADULT);

        assertThat(check(inB, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL)
                        .reason())
                .isEqualTo(Reason.PATIENT_NOT_FOUND);
        assertRefused(() -> inClinic(CLINIC_A, () -> consents.getConsents(inB)), HttpStatus.NOT_FOUND);
        assertRefused(() -> revoke(inB, ContactPurpose.MARKETING, ContactChannel.EMAIL, null), HttpStatus.NOT_FOUND);
    }

    /** The notifications call it from processes without a user (M07): only the active clinic is needed. */
    @Test
    void theModuleApiNeedsNoUser() {
        UUID patient = patient(CLINIC_A, 0, ADULT);
        grant(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL, remindersText, null);
        TestSecurityContextHolder.clearContext();

        assertThat(check(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL)
                        .allowed())
                .isTrue();
    }

    @Test
    void readsAndRecordsAreAuditedButTheModuleApiIsNot() throws SQLException {
        UUID patient = patient(CLINIC_A, 0, ADULT);
        UUID record = grant(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL, remindersText, null)
                .id();
        inClinic(CLINIC_A, () -> consents.getConsents(patient));
        inClinic(CLINIC_A, () -> consents.getHistory(patient));
        check(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL);

        assertThat(AuditLogDatabase.entries(CLINIC_A, record))
                .extracting(StoredEntry::action, StoredEntry::entityType, StoredEntry::outcome)
                .containsExactly(tuple("CREATE", "CONSENT_RECORD", "SUCCESS"));
        assertThat(AuditLogDatabase.entries(CLINIC_A, patient).stream()
                        .filter(entry -> !entry.entityType().equals("PATIENT")))
                .extracting(StoredEntry::action, StoredEntry::entityType, StoredEntry::outcome)
                .containsExactly(
                        tuple("READ", "PATIENT_CONSENTS", "SUCCESS"), tuple("READ", "PATIENT_CONSENTS", "SUCCESS"));
    }

    @Test
    @WithJwtUser(roles = "FACTURACION")
    void billingRevokesButNeverGrants() {
        UUID patient = patient(CLINIC_A, 0, ADULT);

        assertThatThrownBy(() -> grant(patient, ContactPurpose.MARKETING, ContactChannel.EMAIL, marketingText, null))
                .isInstanceOf(AccessDeniedException.class);
        revoke(patient, ContactPurpose.MARKETING, ContactChannel.EMAIL, null);

        assertThat(check(patient, ContactPurpose.MARKETING, ContactChannel.EMAIL)
                        .reason())
                .isEqualTo(Reason.REVOKED);
    }

    @Test
    @WithJwtUser(roles = {"ODONTOLOGO"})
    void aDentistGrants() {
        UUID patient = patient(CLINIC_A, 0, ADULT);

        grant(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.SMS, remindersText, null);

        assertThat(check(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.SMS)
                        .allowed())
                .isTrue();
    }

    @Test
    void onlyAnAdministratorPublishesTexts() {
        assertThatThrownBy(() -> inClinic(
                        CLINIC_A, () -> consents.publishText(ContactPurpose.MARKETING, "es", "Texto inventado")))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @WithJwtUser(roles = "ADMIN_CLINICA")
    void textVersionsAreNumberedPerPurposeAndLanguage() {
        ConsentTextDetails second = inClinic(
                CLINIC_A, () -> consents.publishText(ContactPurpose.APPOINTMENT_REMINDERS, "es", "Texto inventado 2"));
        ConsentTextDetails inCatalan = inClinic(
                CLINIC_A, () -> consents.publishText(ContactPurpose.APPOINTMENT_REMINDERS, "ca", "Text inventat"));

        assertThat(second.version()).isEqualTo(2);
        assertThat(second.publishedBy()).isEqualTo(UUID.fromString(WithJwtUser.DEFAULT_SUB));
        assertThat(inClinic(CLINIC_A, consents::listTexts))
                .filteredOn(text -> text.purpose() == ContactPurpose.APPOINTMENT_REMINDERS)
                .extracting(ConsentTextDetails::id, ConsentTextDetails::language, ConsentTextDetails::version)
                .containsExactly(
                        tuple(inCatalan.id(), "ca", 1), tuple(second.id(), "es", 2), tuple(remindersText, "es", 1));
        assertThat(inClinic(CLINIC_B, consents::listTexts)).isEmpty();
    }

    /**
     * Two administrators publish the same text at once: the second one computes the same number, waits for the first
     * one's row and, when it commits, gets a 409 instead of a database error.
     */
    @Test
    @WithJwtUser(roles = "ADMIN_CLINICA")
    void aTextPublishedAtTheSameTimeIsAConflict() throws Exception {
        try (Connection first = TestPostgresConfiguration.connectAsApplication();
                ExecutorService executor = Executors.newSingleThreadExecutor()) {
            first.setAutoCommit(false);
            try (PreparedStatement tenant = first.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
                tenant.setString(1, CLINIC_A.toString());
                tenant.execute();
            }
            try (PreparedStatement insert = first.prepareStatement("""
                    INSERT INTO consent_text (id, tenant_id, purpose, language, text_version, body, created_at,
                                              updated_at)
                    VALUES (?, ?, 'APPOINTMENT_REMINDERS', 'es', 2, 'Texto inventado a la vez', now(), now())
                    """)) {
                insert.setObject(1, UUID.randomUUID());
                insert.setObject(2, CLINIC_A);
                insert.executeUpdate();
            }
            Future<?> commitWhenTheSecondWaits = executor.submit(() -> {
                awaitWaitingForLocks();
                first.commit();
                return null;
            });

            assertRefused(
                    () -> inClinic(
                            CLINIC_A,
                            () -> consents.publishText(ContactPurpose.APPOINTMENT_REMINDERS, "es", "Texto inventado")),
                    HttpStatus.CONFLICT);
            commitWhenTheSecondWaits.get(15, TimeUnit.SECONDS);
        }
        assertThat(inClinic(CLINIC_A, consents::listTexts))
                .filteredOn(text -> text.purpose() == ContactPurpose.APPOINTMENT_REMINDERS)
                .extracting(ConsentTextDetails::version)
                .containsExactly(2, 1);
    }

    /** Deactivates the patient as the user of the test does, through the service. */
    /** ADR 0031: every purpose is offered until the clinic chooses otherwise. */
    @Test
    @WithJwtUser(roles = "ADMIN_CLINICA")
    void everyPurposeIsOfferedUntilTheClinicChooses() {
        assertThat(inClinic(CLINIC_A, () -> purposes.list()))
                .extracting(PurposeDetails::purpose, PurposeDetails::offered)
                .containsExactly(
                        tuple(ContactPurpose.APPOINTMENT_REMINDERS, true),
                        tuple(ContactPurpose.SERVICE_NOTICES, true),
                        tuple(ContactPurpose.MARKETING, true));
    }

    /**
     * ADR 0031: a purpose the clinic stops offering is "no" even for a patient whose last record is a grant, and no
     * grant is recorded for it, but every record is kept.
     */
    @Test
    @WithJwtUser(roles = "ADMIN_CLINICA")
    void aPurposeTheClinicStopsOfferingIsNoAndKeepsItsRecords() {
        UUID patient = patient(CLINIC_A, 0, ADULT);
        grant(patient, ContactPurpose.MARKETING, ContactChannel.EMAIL, marketingText, null);

        List<PurposeDetails> chosen = choose(ContactPurpose.MARKETING, false);

        assertThat(chosen)
                .extracting(PurposeDetails::purpose, PurposeDetails::offered)
                .contains(tuple(ContactPurpose.MARKETING, false), tuple(ContactPurpose.SERVICE_NOTICES, true));
        assertThat(check(patient, ContactPurpose.MARKETING, ContactChannel.EMAIL))
                .extracting(ContactPermission::allowed, ContactPermission::reason)
                .containsExactly(false, Reason.PURPOSE_DISABLED);
        assertThat(check(patient, ContactPurpose.MARKETING, ContactChannel.SMS).reason())
                .isEqualTo(Reason.PURPOSE_DISABLED);
        assertRefused(
                () -> grant(patient, ContactPurpose.MARKETING, ContactChannel.SMS, marketingText, null),
                HttpStatus.CONFLICT);
        assertThat(inClinic(CLINIC_A, () -> consents.getHistory(patient)))
                .extracting(ConsentRecordDetails::purpose, ConsentRecordDetails::channel, ConsentRecordDetails::action)
                .containsExactly(tuple(ContactPurpose.MARKETING, ContactChannel.EMAIL, ConsentAction.GRANTED));
        ConsentStatus marketingByEmail = inClinic(CLINIC_A, () -> consents.getConsents(patient)).consents().stream()
                .filter(status ->
                        status.purpose() == ContactPurpose.MARKETING && status.channel() == ContactChannel.EMAIL)
                .findFirst()
                .orElseThrow();
        assertThat(marketingByEmail.allowed()).isFalse();
        assertThat(marketingByEmail.offered()).isFalse();
        assertThat(marketingByEmail.current()).isNotNull();
    }

    /** The other purposes are not affected by the one the clinic stops offering. */
    @Test
    @WithJwtUser(roles = "ADMIN_CLINICA")
    void stoppingOnePurposeLeavesTheOthersAsTheyAre() {
        UUID patient = patient(CLINIC_A, 0, ADULT);
        grant(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL, remindersText, null);

        choose(ContactPurpose.MARKETING, false);

        assertThat(check(patient, ContactPurpose.APPOINTMENT_REMINDERS, ContactChannel.EMAIL)
                        .reason())
                .isEqualTo(Reason.GRANTED);
        assertThat(check(patient, ContactPurpose.SERVICE_NOTICES, ContactChannel.EMAIL)
                        .reason())
                .isEqualTo(Reason.NO_CONSENT);
    }

    /** ADR 0031: offering the purpose again lets the last record decide: grants count again, revocations stay. */
    @Test
    @WithJwtUser(roles = "ADMIN_CLINICA")
    void offeringAPurposeAgainRestoresTheGrantsThatWereNotRevoked() {
        UUID patient = patient(CLINIC_A, 0, ADULT);
        grant(patient, ContactPurpose.MARKETING, ContactChannel.EMAIL, marketingText, null);
        grant(patient, ContactPurpose.MARKETING, ContactChannel.SMS, marketingText, null);
        revoke(patient, ContactPurpose.MARKETING, ContactChannel.SMS, null);

        choose(ContactPurpose.MARKETING, false);
        choose(ContactPurpose.MARKETING, true);

        assertThat(check(patient, ContactPurpose.MARKETING, ContactChannel.EMAIL))
                .extracting(ContactPermission::allowed, ContactPermission::reason)
                .containsExactly(true, Reason.GRANTED);
        assertThat(check(patient, ContactPurpose.MARKETING, ContactChannel.SMS).reason())
                .isEqualTo(Reason.REVOKED);
        assertThat(check(patient, ContactPurpose.MARKETING, ContactChannel.WHATSAPP)
                        .reason())
                .isEqualTo(Reason.NO_CONSENT);
    }

    /** ADR 0031: withdrawing is the patient's right, so a purpose the clinic does not offer is still revoked. */
    @Test
    @WithJwtUser(roles = "ADMIN_CLINICA")
    void aPurposeTheClinicDoesNotOfferIsStillRevoked() {
        UUID patient = patient(CLINIC_A, 0, ADULT);
        grant(patient, ContactPurpose.MARKETING, ContactChannel.EMAIL, marketingText, null);
        choose(ContactPurpose.MARKETING, false);

        ConsentRecordDetails revocation = revoke(patient, ContactPurpose.MARKETING, ContactChannel.EMAIL, null);
        choose(ContactPurpose.MARKETING, true);

        assertThat(revocation.action()).isEqualTo(ConsentAction.REVOKED);
        assertThat(check(patient, ContactPurpose.MARKETING, ContactChannel.EMAIL)
                        .reason())
                .isEqualTo(Reason.REVOKED);
    }

    /** The patient's own state comes first: a soft-deleted patient is inactive whatever the clinic offers. */
    @Test
    @WithJwtUser(roles = "ADMIN_CLINICA")
    void anInactivePatientIsInactiveBeforeThePurposeIsLookedAt() {
        UUID patient = patient(CLINIC_A, 0, ADULT);
        choose(ContactPurpose.MARKETING, false);
        deactivate(patient);

        assertThat(check(patient, ContactPurpose.MARKETING, ContactChannel.EMAIL)
                        .reason())
                .isEqualTo(Reason.PATIENT_INACTIVE);
    }

    /** Each clinic chooses its own purposes: B still offers, grants and answers yes for what A stopped. */
    @Test
    @WithJwtUser(roles = "ADMIN_CLINICA")
    void aClinicsChoiceDoesNotReachAnotherClinic() {
        UUID textB = publish(CLINIC_B, ContactPurpose.MARKETING);
        UUID patientB = patient(CLINIC_B, 5, ADULT);
        inClinic(
                CLINIC_B,
                () -> consents.grant(
                        patientB,
                        new GrantData(
                                ContactPurpose.MARKETING, ContactChannel.EMAIL, ConsentMethod.IN_PERSON, textB, null)));

        choose(ContactPurpose.MARKETING, false);

        assertThat(inClinic(CLINIC_B, () -> purposes.list()))
                .extracting(PurposeDetails::offered)
                .containsOnly(true);
        assertThat(TenantContext.callAs(
                        CLINIC_B,
                        () -> contactConsents.check(patientB, ContactPurpose.MARKETING, ContactChannel.EMAIL)))
                .extracting(ContactPermission::allowed, ContactPermission::reason)
                .containsExactly(true, Reason.GRANTED);
        inClinic(
                CLINIC_B,
                () -> consents.grant(
                        patientB,
                        new GrantData(
                                ContactPurpose.MARKETING, ContactChannel.SMS, ConsentMethod.IN_PERSON, textB, null)));
    }

    /** Offering a purpose the clinic never stopped offering stores and audits nothing. */
    @Test
    @WithJwtUser(roles = "ADMIN_CLINICA")
    void offeringAPurposeNeverStoppedStoresNothing() {
        assertThat(choose(ContactPurpose.SERVICE_NOTICES, true))
                .extracting(PurposeDetails::offered)
                .containsOnly(true);

        assertThat(asClinic(CLINIC_A, () -> purposeSettings.findByPurpose(ContactPurpose.SERVICE_NOTICES)))
                .isEmpty();
    }

    /** Choosing what is already stored changes nothing; every change is audited. */
    @Test
    @WithJwtUser(roles = "ADMIN_CLINICA")
    void choicesAreAuditedAndRepeatingOneChangesNothing() throws SQLException {
        choose(ContactPurpose.MARKETING, false);
        choose(ContactPurpose.MARKETING, false);
        choose(ContactPurpose.MARKETING, true);

        UUID setting = asClinic(
                        CLINIC_A,
                        () -> purposeSettings
                                .findByPurpose(ContactPurpose.MARKETING)
                                .orElseThrow())
                .getId();
        assertThat(AuditLogDatabase.entries(CLINIC_A, setting))
                .extracting(StoredEntry::action, StoredEntry::entityType, StoredEntry::outcome)
                .containsExactly(
                        tuple("CREATE", "CONSENT_PURPOSE", "SUCCESS"), tuple("UPDATE", "CONSENT_PURPOSE", "SUCCESS"));
    }

    @Test
    void onlyAnAdministratorReadsOrChoosesThePurposes() {
        assertThatThrownBy(() -> inClinic(CLINIC_A, () -> purposes.list())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> choose(ContactPurpose.MARKETING, false)).isInstanceOf(AccessDeniedException.class);
    }

    private List<PurposeDetails> choose(ContactPurpose purpose, boolean offered) {
        return inClinic(CLINIC_A, () -> purposes.choose(purpose, offered));
    }

    private void deactivate(UUID patient) {
        inClinic(CLINIC_A, () -> {
            patientRecords.deactivate(patient, PatientDeactivationReason.DUPLICATE);
            return null;
        });
    }

    private ContactPermission check(UUID patient, ContactPurpose purpose, ContactChannel channel) {
        return TenantContext.callAs(CLINIC_A, () -> contactConsents.check(patient, purpose, channel));
    }

    private ConsentRecordDetails grant(
            UUID patient, ContactPurpose purpose, ContactChannel channel, UUID text, @Nullable UUID representative) {
        return inClinic(
                CLINIC_A,
                () -> consents.grant(
                        patient, new GrantData(purpose, channel, ConsentMethod.IN_PERSON, text, representative)));
    }

    private ConsentRecordDetails revoke(
            UUID patient, ContactPurpose purpose, ContactChannel channel, @Nullable UUID representative) {
        return inClinic(
                CLINIC_A,
                () -> consents.revoke(
                        patient, new RevocationData(purpose, channel, ConsentMethod.PHONE, representative)));
    }

    private UUID publishText(ContactPurpose purpose) {
        return publish(CLINIC_A, purpose);
    }

    /** A text stored as it is published, without the administrator's role the tests do not have. */
    private UUID publish(UUID clinic, ContactPurpose purpose) {
        return asClinic(clinic, () -> {
                    int next = texts.findLastVersion(purpose, "es") + 1;
                    return texts.save(new ConsentText(purpose, "es", next, "Texto legal inventado de " + purpose));
                })
                .getId();
    }

    private UUID patient(UUID clinic, int n, @Nullable LocalDate birthDate) {
        TestData.Person person = TestData.person(n);
        return asClinic(clinic, () -> {
                    Patient patient = new Patient(n + 1, person.givenName(), person.familyName());
                    patient.setBirthDate(birthDate);
                    return patients.save(patient);
                })
                .getId();
    }

    private UUID contact(UUID patient, PatientContactKind kind) {
        return asClinic(CLINIC_A, () -> contacts.save(new PatientContact(patient, kind, "Contacto inventado")))
                .getId();
    }

    private static void assertRefused(Runnable action, HttpStatusCode status) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        ErrorResponseException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(status));
    }

    /** A call to the service, outside any transaction, as the controllers make it: audited reads need it. */
    private static <T> T inClinic(UUID clinic, Supplier<T> work) {
        return TenantContext.callAs(clinic, work::get);
    }

    /** Waits, polling {@code pg_locks}, until a transaction waits for a row another one holds. */
    private static void awaitWaitingForLocks() throws Exception {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
        while (true) {
            try (Connection connection = TestPostgresConfiguration.connectAsOwner();
                    PreparedStatement statement = connection.prepareStatement(
                            "SELECT count(*) FROM pg_locks WHERE NOT granted AND locktype = 'transactionid'");
                    ResultSet waiting = statement.executeQuery()) {
                waiting.next();
                if (waiting.getLong(1) > 0) {
                    return;
                }
            }
            if (Instant.now().isAfter(deadline)) {
                throw new AssertionError("The second publication never waited for the first one");
            }
            Thread.sleep(20);
        }
    }

    private <T> T asClinic(UUID clinic, Supplier<T> work) {
        return TenantContext.callAs(clinic, () -> transaction.execute(status -> work.get()));
    }
}
