package es.crisbr.dentasoft.patients.internal;

import es.crisbr.dentasoft.audit.AuditEntityType;
import es.crisbr.dentasoft.audit.AuditedEntityId;
import es.crisbr.dentasoft.audit.AuditedRead;
import es.crisbr.dentasoft.patients.ConsentAction;
import es.crisbr.dentasoft.patients.ConsentMethod;
import es.crisbr.dentasoft.patients.ContactChannel;
import es.crisbr.dentasoft.patients.ContactConsents;
import es.crisbr.dentasoft.patients.ContactPermission;
import es.crisbr.dentasoft.patients.ContactPermission.Reason;
import es.crisbr.dentasoft.patients.ContactPurpose;
import es.crisbr.dentasoft.patients.PatientContactKind;
import es.crisbr.dentasoft.patients.persistence.ConsentPurposeSettingRepository;
import es.crisbr.dentasoft.patients.persistence.ConsentRecord;
import es.crisbr.dentasoft.patients.persistence.ConsentRecordRepository;
import es.crisbr.dentasoft.patients.persistence.ConsentText;
import es.crisbr.dentasoft.patients.persistence.ConsentTextRepository;
import es.crisbr.dentasoft.patients.persistence.Patient;
import es.crisbr.dentasoft.patients.persistence.PatientContactRepository;
import es.crisbr.dentasoft.patients.persistence.PatientRepository;
import es.crisbr.dentasoft.tenancy.ClinicDirectory;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The patients' consents to be contacted and the clinic's legal texts (M04-T04, ADR 0028). Grants and revocations
 * are only added; the last one of a patient, purpose and channel is the current state, and without any the answer is
 * "no".
 *
 * <p>Nothing here is logged: the errors name no patient, contact or text.
 */
@Service
public class Consents implements ContactConsents {

    /** Who records a grant: the clinic's roles that attend the patient. */
    private static final String GRANTERS = "hasAnyRole('ADMIN_CLINICA', 'ODONTOLOGO', 'HIGIENISTA', 'RECEPCION')";

    /** Who records a revocation and reads the consents: every clinic role, because a revocation favours the patient. */
    private static final String REVOKERS =
            "hasAnyRole('ADMIN_CLINICA', 'ODONTOLOGO', 'HIGIENISTA', 'RECEPCION', 'FACTURACION')";

    /** Who publishes the clinic's legal texts. */
    private static final String ADMIN = "hasRole('ADMIN_CLINICA')";

    /** Below this age a patient does not consent on their own (LOPDGDD art. 7). */
    static final int AGE_OF_CONSENT = 14;

    /** The clinics' default zone (V001), when the clinic has none. */
    private static final ZoneId DEFAULT_ZONE = ZoneId.of("Europe/Madrid");

    private final PatientRepository patients;
    private final PatientContactRepository contacts;
    private final ConsentRecordRepository records;
    private final ConsentTextRepository texts;
    private final ConsentPurposeSettingRepository purposes;
    private final ClinicDirectory clinics;

    Consents(
            PatientRepository patients,
            PatientContactRepository contacts,
            ConsentRecordRepository records,
            ConsentTextRepository texts,
            ConsentPurposeSettingRepository purposes,
            ClinicDirectory clinics) {
        this.patients = patients;
        this.contacts = contacts;
        this.records = records;
        this.texts = texts;
        this.purposes = purposes;
        this.clinics = clinics;
    }

    @Override
    @Transactional(readOnly = true)
    public ContactPermission check(UUID patientId, ContactPurpose purpose, ContactChannel channel) {
        Patient patient = patients.findById(patientId).orElse(null);
        Reason reason;
        if (patient == null) {
            reason = Reason.PATIENT_NOT_FOUND;
        } else if (patient.isDeleted()) {
            reason = Reason.PATIENT_INACTIVE;
        } else if (!isOffered(purpose)) {
            reason = Reason.PURPOSE_DISABLED;
        } else {
            reason = records.findFirstByPatientIdAndPurposeAndChannelOrderBySequenceNumberDesc(
                            patientId, purpose, channel)
                    .map(last -> last.getAction() == ConsentAction.GRANTED ? Reason.GRANTED : Reason.REVOKED)
                    .orElse(Reason.NO_CONSENT);
        }
        return new ContactPermission(patientId, purpose, channel, reason);
    }

    /**
     * The current state of every purpose and channel for the patient: the last record of each, or none, which means
     * "no", and whether the clinic offers the purpose. A purpose the clinic does not offer is "no" whatever its last
     * record is.
     *
     * @throws PatientNotFoundException if the active clinic has no patient in use with {@code patientId}
     */
    @AuditedRead(AuditEntityType.PATIENT_CONSENTS)
    @PreAuthorize(REVOKERS)
    @Transactional(readOnly = true)
    public PatientConsents getConsents(@AuditedEntityId UUID patientId) {
        Patient patient = find(patientId);
        Map<Key, ConsentRecord> current = records.findCurrentOfPatient(patient.getId()).stream()
                .collect(Collectors.toMap(Key::of, Function.identity()));
        Map<ContactPurpose, Boolean> offeredByPurpose = ConsentPurposes.offeredByPurpose(purposes);
        List<ConsentStatus> statuses = new ArrayList<>();
        for (ContactPurpose purpose : ContactPurpose.values()) {
            boolean offered = offeredByPurpose.getOrDefault(purpose, true);
            for (ContactChannel channel : ContactChannel.values()) {
                ConsentRecord last = current.get(new Key(purpose, channel));
                statuses.add(new ConsentStatus(
                        purpose,
                        channel,
                        offered && last != null && last.getAction() == ConsentAction.GRANTED,
                        offered,
                        last == null ? null : ConsentRecordDetails.of(last)));
            }
        }
        return new PatientConsents(patient.getId(), statuses);
    }

    /**
     * Every grant and revocation of the patient, oldest first.
     *
     * @throws PatientNotFoundException if the active clinic has no patient in use with {@code patientId}
     */
    @AuditedRead(AuditEntityType.PATIENT_CONSENTS)
    @PreAuthorize(REVOKERS)
    @Transactional(readOnly = true)
    public List<ConsentRecordDetails> getHistory(@AuditedEntityId UUID patientId) {
        Patient patient = find(patientId);
        return records.findByPatientIdOrderBySequenceNumber(patient.getId()).stream()
                .map(ConsentRecordDetails::of)
                .toList();
    }

    /**
     * Records that the patient, or their guardian, agrees to be contacted for a purpose on a channel, having accepted
     * a version of the clinic's legal text for that purpose.
     *
     * @throws PatientNotFoundException if the active clinic has no patient in use with {@code patientId}
     * @throws PurposeNotOfferedException if the clinic does not offer the purpose (ADR 0031)
     * @throws InvalidConsentTextException if the text is not the active clinic's, or is of another purpose
     * @throws BirthDateRequiredException if the patient's date of birth is unknown
     * @throws RepresentativeRequiredException if the patient is under 14 and no guardian consents for them
     * @throws InvalidRepresentativeException if the representative is not a guardian in use of the patient
     */
    @PreAuthorize(GRANTERS)
    @Transactional
    public ConsentRecordDetails grant(UUID patientId, GrantData data) {
        Patient patient = lockInUse(patientId);
        if (!isOffered(data.purpose())) {
            throw new PurposeNotOfferedException();
        }
        ConsentText text = texts.findById(data.consentTextId())
                .filter(found -> found.getPurpose() == data.purpose())
                .orElseThrow(InvalidConsentTextException::new);
        LocalDate birthDate = patient.getBirthDate();
        if (birthDate == null) {
            throw new BirthDateRequiredException();
        }
        if (data.representativeContactId() == null && isUnderAgeOfConsent(birthDate)) {
            throw new RepresentativeRequiredException();
        }
        requireGuardian(patient, data.representativeContactId());
        ConsentRecord grant = ConsentRecord.grant(
                patient.getId(),
                data.purpose(),
                data.channel(),
                data.obtainedVia(),
                text.getId(),
                data.representativeContactId(),
                null);
        return ConsentRecordDetails.of(records.saveAndFlush(grant));
    }

    /**
     * Records that the patient withdraws, or refuses, their consent to be contacted for a purpose on a channel. It
     * counts as soon as the transaction commits, and needs no previous grant. It is allowed even for a purpose the
     * clinic no longer offers: withdrawing is the patient's right, and the revocation still counts if the clinic offers
     * the purpose again.
     *
     * @throws PatientNotFoundException if the active clinic has no patient in use with {@code patientId}
     * @throws InvalidRepresentativeException if the representative is not a guardian in use of the patient
     */
    @PreAuthorize(REVOKERS)
    @Transactional
    public ConsentRecordDetails revoke(UUID patientId, RevocationData data) {
        Patient patient = lockInUse(patientId);
        requireGuardian(patient, data.representativeContactId());
        ConsentRecord revocation = ConsentRecord.revocation(
                patient.getId(),
                data.purpose(),
                data.channel(),
                data.obtainedVia(),
                data.representativeContactId(),
                null);
        return ConsentRecordDetails.of(records.saveAndFlush(revocation));
    }

    /** Every version of the clinic's legal texts: by purpose and language, newest first. */
    @PreAuthorize(GRANTERS)
    @Transactional(readOnly = true)
    public List<ConsentTextDetails> listTexts() {
        return texts.findAllInOrder().stream().map(ConsentTextDetails::of).toList();
    }

    /**
     * Publishes a new version of the clinic's legal text for {@code purpose} in {@code language}: the next number
     * after the last one. Published texts never change.
     *
     * @param language ISO 639-1 code, lower case
     * @throws ConsentTextVersionConflictException if another version was published at the same time
     */
    @PreAuthorize(ADMIN)
    @Transactional
    public ConsentTextDetails publishText(ContactPurpose purpose, String language, String body) {
        int next = texts.findLastVersion(purpose, language) + 1;
        try {
            return ConsentTextDetails.of(texts.saveAndFlush(new ConsentText(purpose, language, next, body)));
        } catch (DataIntegrityViolationException refused) {
            // Only the unique version number clashes with a publication made at the same time; anything else the
            // database refuses is not a race, and retrying would not help.
            if (isUniqueViolation(refused)) {
                throw new ConsentTextVersionConflictException();
            }
            throw refused;
        }
    }

    /** Whether PostgreSQL refused the statement for a duplicate key (SQLSTATE 23505). */
    private static boolean isUniqueViolation(Throwable refused) {
        for (Throwable cause = refused; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && "23505".equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }

    /** Whether the active clinic offers {@code purpose}: a purpose without a stored choice is offered. */
    private boolean isOffered(ContactPurpose purpose) {
        return purposes.findByPurpose(purpose)
                .map(setting -> setting.isOffered())
                .orElse(true);
    }

    private boolean isUnderAgeOfConsent(LocalDate birthDate) {
        ZoneId zone = clinics.timeZone(TenantContext.current()).orElse(DEFAULT_ZONE);
        return birthDate.plusYears(AGE_OF_CONSENT).isAfter(LocalDate.now(zone));
    }

    /** A representative, if any, is a guardian in use of the same patient (the database checks the clinic too). */
    private void requireGuardian(Patient patient, @Nullable UUID representativeContactId) {
        if (representativeContactId == null) {
            return;
        }
        contacts.findById(representativeContactId)
                .filter(contact -> contact.getPatientId().equals(patient.getId()))
                .filter(contact -> contact.getKind() == PatientContactKind.GUARDIAN)
                .filter(contact -> !contact.isDeleted())
                .orElseThrow(InvalidRepresentativeException::new);
    }

    /**
     * The patient, if in use. Hibernate only finds the active clinic's patients: another clinic's id is not found
     * either. A deactivated patient is not found by anyone here, not even {@code ADMIN_CLINICA}: their consents are
     * reached only through the export (ADR 0029).
     */
    private Patient find(UUID patientId) {
        return patients.findById(patientId)
                .filter(patient -> !patient.isDeleted())
                .orElseThrow(PatientNotFoundException::new);
    }

    /**
     * The patient, locked until the transaction ends, so the records of a patient are numbered in the order they
     * commit. A soft-deleted patient's consents are not changed.
     */
    private Patient lockInUse(UUID patientId) {
        Patient patient = patients.findByIdForUpdate(patientId).orElseThrow(PatientNotFoundException::new);
        if (patient.isDeleted()) {
            throw new PatientNotFoundException();
        }
        return patient;
    }

    private record Key(ContactPurpose purpose, ContactChannel channel) {
        static Key of(ConsentRecord record) {
            return new Key(record.getPurpose(), record.getChannel());
        }
    }

    /** A grant: the text the patient accepted and, for a minor, the guardian who consents for them. */
    public record GrantData(
            ContactPurpose purpose,
            ContactChannel channel,
            ConsentMethod obtainedVia,
            UUID consentTextId,
            @Nullable UUID representativeContactId) {}

    /** A revocation: the guardian who revokes for the patient, if it is not the patient. */
    public record RevocationData(
            ContactPurpose purpose,
            ContactChannel channel,
            ConsentMethod obtainedVia,
            @Nullable UUID representativeContactId) {}

    /** The current state of every purpose and channel of a patient. */
    public record PatientConsents(UUID patientId, List<ConsentStatus> consents) {}

    /**
     * The state of one purpose and channel: allowed only when the clinic offers the purpose and the last record is a
     * grant; {@code current} is {@code null} when there is no record, which means "no".
     */
    public record ConsentStatus(
            ContactPurpose purpose,
            ContactChannel channel,
            boolean allowed,
            boolean offered,
            @Nullable ConsentRecordDetails current) {}

    /** One grant or revocation, with its evidence: who recorded it, when and how. */
    public record ConsentRecordDetails(
            UUID id,
            ContactPurpose purpose,
            ContactChannel channel,
            ConsentAction action,
            ConsentMethod obtainedVia,
            @Nullable UUID consentTextId,
            @Nullable UUID representativeContactId,
            @Nullable UUID evidenceDocumentId,
            Instant recordedAt,
            @Nullable UUID recordedBy) {

        static ConsentRecordDetails of(ConsentRecord record) {
            return new ConsentRecordDetails(
                    record.getId(),
                    record.getPurpose(),
                    record.getChannel(),
                    record.getAction(),
                    record.getObtainedVia(),
                    record.getConsentTextId(),
                    record.getRepresentativeContactId(),
                    record.getEvidenceDocumentId(),
                    record.getCreatedAt(),
                    record.getCreatedBy());
        }
    }

    /** One version of a legal text: its date is when it was published. */
    public record ConsentTextDetails(
            UUID id,
            ContactPurpose purpose,
            String language,
            int version,
            String body,
            Instant publishedAt,
            @Nullable UUID publishedBy) {

        static ConsentTextDetails of(ConsentText text) {
            return new ConsentTextDetails(
                    text.getId(),
                    text.getPurpose(),
                    text.getLanguage(),
                    text.getTextVersion(),
                    text.getBody(),
                    text.getCreatedAt(),
                    text.getCreatedBy());
        }
    }
}
