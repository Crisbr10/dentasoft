package app.dentasoft.patients.internal;

import app.dentasoft.patients.AdministrativeSex;
import app.dentasoft.patients.AllergySeverity;
import app.dentasoft.patients.AllergyWithdrawalReason;
import app.dentasoft.patients.ConsentAction;
import app.dentasoft.patients.ConsentMethod;
import app.dentasoft.patients.ContactChannel;
import app.dentasoft.patients.ContactPurpose;
import app.dentasoft.patients.LastCareSource;
import app.dentasoft.patients.LegalHoldReason;
import app.dentasoft.patients.PatientContactKind;
import app.dentasoft.patients.PatientDataExportSection;
import app.dentasoft.patients.PatientDeactivationReason;
import app.dentasoft.patients.PatientStatusAction;
import app.dentasoft.patients.internal.PatientRetentions.PatientRetentionDetails;
import app.dentasoft.patients.persistence.Allergy;
import app.dentasoft.patients.persistence.AllergyRepository;
import app.dentasoft.patients.persistence.AllergyVersion;
import app.dentasoft.patients.persistence.AllergyVersionRepository;
import app.dentasoft.patients.persistence.ClinicalChange;
import app.dentasoft.patients.persistence.ConsentRecord;
import app.dentasoft.patients.persistence.ConsentRecordRepository;
import app.dentasoft.patients.persistence.ConsentText;
import app.dentasoft.patients.persistence.ConsentTextRepository;
import app.dentasoft.patients.persistence.MedicalHistory;
import app.dentasoft.patients.persistence.MedicalHistoryRepository;
import app.dentasoft.patients.persistence.MedicalHistoryVersion;
import app.dentasoft.patients.persistence.MedicalHistoryVersionRepository;
import app.dentasoft.patients.persistence.Patient;
import app.dentasoft.patients.persistence.PatientContact;
import app.dentasoft.patients.persistence.PatientContactRepository;
import app.dentasoft.patients.persistence.PatientErasure;
import app.dentasoft.patients.persistence.PatientErasureRepository;
import app.dentasoft.patients.persistence.PatientLegalHoldRepository;
import app.dentasoft.patients.persistence.PatientRepository;
import app.dentasoft.patients.persistence.PatientStatusChange;
import app.dentasoft.patients.persistence.PatientStatusChangeRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * The patients module's own sections of the patient's data export ({@link PatientExports}), in the order the document
 * shows them. Each reads through its repositories, inside the export's transaction, and returns records made for the
 * export: a change to one of them is a change of the documented format.
 *
 * <p>No record prints a personal or clinical value in its {@code toString()}: only ids and counts.
 */
final class PatientExportSections {

    private PatientExportSections() {}

    private static PatientNotFoundException notFound() {
        return new PatientNotFoundException();
    }

    // Patient

    @Component
    @Order(100)
    static class PatientSection implements PatientDataExportSection {

        private final PatientRepository patients;
        private final PatientStatusChangeRepository statusChanges;

        PatientSection(PatientRepository patients, PatientStatusChangeRepository statusChanges) {
            this.patients = patients;
            this.statusChanges = statusChanges;
        }

        @Override
        public String name() {
            return "patient";
        }

        @Override
        public Set<String> tables() {
            return Set.of("patient");
        }

        @Override
        public ExportedPatient content(UUID patientId) {
            return exported(patients.findById(patientId).orElseThrow(PatientExportSections::notFound));
        }

        /** The patient is hidden from {@code findById}: the legal export reads them with their own query. */
        @Override
        public ExportedPatient contentOfBlocked(UUID patientId) {
            return exported(patients.findBlockedById(patientId).orElseThrow(PatientExportSections::notFound));
        }

        private ExportedPatient exported(Patient patient) {
            UUID patientId = patient.getId();
            String reason = patient.isDeleted()
                    ? statusChanges
                            .findFirstByPatientIdOrderByPatientVersionDesc(patientId)
                            .filter(change -> change.getAction() == PatientStatusAction.DEACTIVATED)
                            .map(PatientStatusChange::getReason)
                            .orElse(null)
                    : null;
            return new ExportedPatient(
                    patient.getId(),
                    patient.getRecordNumber(),
                    patient.getGivenName(),
                    patient.getFamilyName(),
                    patient.getBirthDate(),
                    patient.getSex(),
                    patient.getNationalId(),
                    patient.getPhone(),
                    patient.getEmail(),
                    patient.getAddressLine(),
                    patient.getPostalCode(),
                    patient.getCity(),
                    patient.getProvince(),
                    patient.getCountryCode(),
                    patient.getPreferredLanguage(),
                    patient.getCreatedAt(),
                    patient.getUpdatedAt(),
                    patient.getDeletedAt(),
                    reason);
        }
    }

    /**
     * The administrative record, with the document decrypted. The deactivation reason is a code of {@link
     * PatientDeactivationReason}, or {@link PatientStatusChange#RETENTION_EXPIRED} for a patient blocked at the end of
     * their retention period.
     */
    record ExportedPatient(
            UUID id,
            long recordNumber,
            String givenName,
            String familyName,
            @Nullable LocalDate birthDate,
            AdministrativeSex sex,
            @Nullable String nationalId,
            @Nullable String phone,
            @Nullable String email,
            @Nullable String addressLine,
            @Nullable String postalCode,
            @Nullable String city,
            @Nullable String province,
            @Nullable String countryCode,
            @Nullable String preferredLanguage,
            Instant createdAt,
            Instant updatedAt,
            @Nullable Instant deactivatedAt,
            @Nullable String deactivationReason) {

        @Override
        public String toString() {
            return "ExportedPatient[id=" + id + "]";
        }
    }

    // Contacts

    @Component
    @Order(200)
    static class ContactsSection implements PatientDataExportSection {

        private final PatientContactRepository contacts;

        ContactsSection(PatientContactRepository contacts) {
            this.contacts = contacts;
        }

        @Override
        public String name() {
            return "contacts";
        }

        @Override
        public Set<String> tables() {
            return Set.of("patient_contact");
        }

        @Override
        public List<ExportedContact> content(UUID patientId) {
            return contacts.findAllByPatientIdOrderById(patientId).stream()
                    .map(ExportedContact::of)
                    .toList();
        }
    }

    /** A contact of the patient, withdrawn ones included. */
    record ExportedContact(
            UUID id,
            PatientContactKind kind,
            String name,
            @Nullable String phone,
            Instant createdAt,
            Instant updatedAt,
            @Nullable Instant deletedAt) {

        static ExportedContact of(PatientContact contact) {
            return new ExportedContact(
                    contact.getId(),
                    contact.getKind(),
                    contact.getName(),
                    contact.getPhone(),
                    contact.getCreatedAt(),
                    contact.getUpdatedAt(),
                    contact.getDeletedAt());
        }

        @Override
        public String toString() {
            return "ExportedContact[id=" + id + "]";
        }
    }

    // Medical history

    @Component
    @Order(300)
    static class MedicalHistorySection implements PatientDataExportSection {

        private final MedicalHistoryRepository histories;
        private final MedicalHistoryVersionRepository versions;

        MedicalHistorySection(MedicalHistoryRepository histories, MedicalHistoryVersionRepository versions) {
            this.histories = histories;
            this.versions = versions;
        }

        @Override
        public String name() {
            return "medicalHistory";
        }

        @Override
        public Set<String> tables() {
            return Set.of("medical_history", "medical_history_version");
        }

        @Override
        public ExportedMedicalHistory content(UUID patientId) {
            MedicalHistory history = histories.findByPatientId(patientId).orElse(null);
            if (history == null) {
                return new ExportedMedicalHistory(null, List.of());
            }
            return new ExportedMedicalHistory(
                    ExportedMedicalHistoryRecord.of(history),
                    versions.findAllByMedicalHistoryIdOrderByRecordVersion(history.getId()).stream()
                            .map(ExportedMedicalHistoryVersion::of)
                            .toList());
        }
    }

    /** The medical history as it is now, if the patient has one, and every version of it, oldest first. */
    record ExportedMedicalHistory(
            @Nullable ExportedMedicalHistoryRecord current, List<ExportedMedicalHistoryVersion> versions) {

        @Override
        public String toString() {
            return "ExportedMedicalHistory[versions=" + versions.size() + "]";
        }
    }

    record ExportedMedicalHistoryRecord(
            UUID id,
            @Nullable String conditions,
            @Nullable String medications,
            @Nullable String notes,
            @Nullable Instant noKnownAllergiesConfirmedAt,
            @Nullable UUID noKnownAllergiesConfirmedBy,
            Instant createdAt,
            Instant updatedAt,
            @Nullable Instant deletedAt) {

        static ExportedMedicalHistoryRecord of(MedicalHistory history) {
            return new ExportedMedicalHistoryRecord(
                    history.getId(),
                    history.getConditions(),
                    history.getMedications(),
                    history.getNotes(),
                    history.getNoKnownAllergiesConfirmedAt(),
                    history.getNoKnownAllergiesConfirmedBy(),
                    history.getCreatedAt(),
                    history.getUpdatedAt(),
                    history.getDeletedAt());
        }

        @Override
        public String toString() {
            return "ExportedMedicalHistoryRecord[id=" + id + "]";
        }
    }

    record ExportedMedicalHistoryVersion(
            long recordVersion,
            ClinicalChange change,
            @Nullable String conditions,
            @Nullable String medications,
            @Nullable String notes,
            @Nullable Instant noKnownAllergiesConfirmedAt,
            @Nullable UUID noKnownAllergiesConfirmedBy,
            Instant createdAt,
            @Nullable UUID createdBy) {

        static ExportedMedicalHistoryVersion of(MedicalHistoryVersion version) {
            return new ExportedMedicalHistoryVersion(
                    version.getRecordVersion(),
                    version.getChange(),
                    version.getConditions(),
                    version.getMedications(),
                    version.getNotes(),
                    version.getNoKnownAllergiesConfirmedAt(),
                    version.getNoKnownAllergiesConfirmedBy(),
                    version.getCreatedAt(),
                    version.getCreatedBy());
        }

        @Override
        public String toString() {
            return "ExportedMedicalHistoryVersion[recordVersion=" + recordVersion + ", change=" + change + "]";
        }
    }

    // Allergies

    @Component
    @Order(400)
    static class AllergiesSection implements PatientDataExportSection {

        private final AllergyRepository allergies;
        private final AllergyVersionRepository versions;

        AllergiesSection(AllergyRepository allergies, AllergyVersionRepository versions) {
            this.allergies = allergies;
            this.versions = versions;
        }

        @Override
        public String name() {
            return "allergies";
        }

        @Override
        public Set<String> tables() {
            return Set.of("allergy", "allergy_version");
        }

        @Override
        public List<ExportedAllergy> content(UUID patientId) {
            // Already ordered by allergy and version: grouping keeps that order within each allergy.
            Map<UUID, List<ExportedAllergyVersion>> byAllergy = versions.findAllOfPatient(patientId).stream()
                    .collect(Collectors.groupingBy(
                            AllergyVersion::getAllergyId,
                            Collectors.mapping(ExportedAllergyVersion::of, Collectors.toList())));
            return allergies.findAllByPatientIdOrderById(patientId).stream()
                    .map(allergy -> ExportedAllergy.of(allergy, byAllergy.getOrDefault(allergy.getId(), List.of())))
                    .toList();
        }
    }

    /** An allergy of the patient, withdrawn ones included, with every version of it, oldest first. */
    record ExportedAllergy(
            UUID id,
            String substance,
            AllergySeverity severity,
            @Nullable String notes,
            Instant createdAt,
            Instant updatedAt,
            @Nullable Instant deletedAt,
            List<ExportedAllergyVersion> versions) {

        static ExportedAllergy of(Allergy allergy, List<ExportedAllergyVersion> versions) {
            return new ExportedAllergy(
                    allergy.getId(),
                    allergy.getSubstance(),
                    allergy.getSeverity(),
                    allergy.getNotes(),
                    allergy.getCreatedAt(),
                    allergy.getUpdatedAt(),
                    allergy.getDeletedAt(),
                    List.copyOf(versions));
        }

        @Override
        public String toString() {
            return "ExportedAllergy[id=" + id + ", versions=" + versions.size() + "]";
        }
    }

    record ExportedAllergyVersion(
            long recordVersion,
            ClinicalChange change,
            String substance,
            AllergySeverity severity,
            @Nullable String notes,
            @Nullable AllergyWithdrawalReason withdrawalReason,
            Instant createdAt,
            @Nullable UUID createdBy) {

        static ExportedAllergyVersion of(AllergyVersion version) {
            return new ExportedAllergyVersion(
                    version.getRecordVersion(),
                    version.getChange(),
                    version.getSubstance(),
                    version.getSeverity(),
                    version.getNotes(),
                    version.getWithdrawalReason(),
                    version.getCreatedAt(),
                    version.getCreatedBy());
        }

        @Override
        public String toString() {
            return "ExportedAllergyVersion[recordVersion=" + recordVersion + ", change=" + change + "]";
        }
    }

    // Consents

    @Component
    @Order(500)
    static class ConsentsSection implements PatientDataExportSection {

        private final ConsentRecordRepository records;
        private final ConsentTextRepository texts;

        ConsentsSection(ConsentRecordRepository records, ConsentTextRepository texts) {
            this.records = records;
            this.texts = texts;
        }

        @Override
        public String name() {
            return "consents";
        }

        /** The texts are the clinic's, not the patient's: they come along because the patient's records cite them. */
        @Override
        public Set<String> tables() {
            return Set.of("consent_record");
        }

        @Override
        public ExportedConsents content(UUID patientId) {
            List<ConsentRecord> stored = records.findByPatientIdOrderBySequenceNumber(patientId);
            Set<UUID> cited = stored.stream()
                    .map(ConsentRecord::getConsentTextId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            return new ExportedConsents(
                    stored.stream().map(ExportedConsentRecord::of).toList(),
                    texts.findAllById(cited).stream()
                            .sorted(Comparator.comparing(ConsentText::getPurpose)
                                    .thenComparing(ConsentText::getLanguage)
                                    .thenComparingInt(ConsentText::getTextVersion))
                            .map(ExportedConsentText::of)
                            .toList());
        }
    }

    /** Every grant and revocation of the patient, in the order they were recorded, and the texts they cite. */
    record ExportedConsents(List<ExportedConsentRecord> records, List<ExportedConsentText> texts) {

        @Override
        public String toString() {
            return "ExportedConsents[records=" + records.size() + ", texts=" + texts.size() + "]";
        }
    }

    record ExportedConsentRecord(
            UUID id,
            @Nullable Long sequenceNumber,
            ContactPurpose purpose,
            ContactChannel channel,
            ConsentAction action,
            ConsentMethod obtainedVia,
            @Nullable UUID consentTextId,
            @Nullable UUID representativeContactId,
            @Nullable UUID evidenceDocumentId,
            Instant createdAt,
            @Nullable UUID createdBy) {

        static ExportedConsentRecord of(ConsentRecord record) {
            return new ExportedConsentRecord(
                    record.getId(),
                    record.getSequenceNumber(),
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

        @Override
        public String toString() {
            return "ExportedConsentRecord[id=" + id + ", action=" + action + "]";
        }
    }

    record ExportedConsentText(
            UUID id, ContactPurpose purpose, String language, int textVersion, String body, Instant createdAt) {

        static ExportedConsentText of(ConsentText text) {
            return new ExportedConsentText(
                    text.getId(),
                    text.getPurpose(),
                    text.getLanguage(),
                    text.getTextVersion(),
                    text.getBody(),
                    text.getCreatedAt());
        }

        @Override
        public String toString() {
            return "ExportedConsentText[id=" + id + "]";
        }
    }

    // Status changes

    @Component
    @Order(600)
    static class StatusChangesSection implements PatientDataExportSection {

        private final PatientStatusChangeRepository statusChanges;

        StatusChangesSection(PatientStatusChangeRepository statusChanges) {
            this.statusChanges = statusChanges;
        }

        @Override
        public String name() {
            return "statusChanges";
        }

        @Override
        public Set<String> tables() {
            return Set.of("patient_status_change");
        }

        @Override
        public List<ExportedStatusChange> content(UUID patientId) {
            return statusChanges.findByPatientIdOrderByPatientVersion(patientId).stream()
                    .map(ExportedStatusChange::of)
                    .toList();
        }
    }

    /** A deactivation or reactivation of the patient, with its reason. */
    record ExportedStatusChange(
            PatientStatusAction action,
            String reason,
            Instant createdAt,
            @Nullable UUID createdBy) {

        static ExportedStatusChange of(PatientStatusChange change) {
            return new ExportedStatusChange(
                    change.getAction(), change.getReason(), change.getCreatedAt(), change.getCreatedBy());
        }

        @Override
        public String toString() {
            // Never the reason: it may tell that the patient died.
            return "ExportedStatusChange[action=" + action + "]";
        }
    }

    // Legal holds

    /** The claims, proceedings and requests that kept or keep the patient's records (M04-T08, ADR 0039). */
    @Component
    @Order(650)
    static class LegalHoldsSection implements PatientDataExportSection {

        private final PatientLegalHoldRepository holds;

        LegalHoldsSection(PatientLegalHoldRepository holds) {
            this.holds = holds;
        }

        @Override
        public String name() {
            return "legalHolds";
        }

        @Override
        public Set<String> tables() {
            return Set.of("patient_legal_hold");
        }

        @Override
        public List<ExportedLegalHold> content(UUID patientId) {
            return holds.findAllByPatientIdOrderByCreatedAtAscIdAsc(patientId).stream()
                    .map(hold -> new ExportedLegalHold(
                            hold.getReason(), hold.getNote(), hold.getCreatedAt(), hold.getReleasedAt()))
                    .toList();
        }
    }

    /** The record of the patient's block, if they were blocked (M04-T08): identifiers and dates only. */
    @Component
    @Order(660)
    static class ErasureSection implements PatientDataExportSection {

        private final PatientErasureRepository erasures;

        ErasureSection(PatientErasureRepository erasures) {
            this.erasures = erasures;
        }

        @Override
        public String name() {
            return "erasure";
        }

        @Override
        public Set<String> tables() {
            return Set.of("patient_erasure");
        }

        @Override
        public PatientErasures.@Nullable ErasureRecord content(UUID patientId) {
            return erasures.findByPatientId(patientId)
                    .map(PatientErasures.ErasureRecord::of)
                    .orElse(null);
        }
    }

    /** A legal hold, with its note decrypted. */
    record ExportedLegalHold(
            LegalHoldReason reason,
            String note,
            Instant placedAt,
            @Nullable Instant releasedAt) {

        /** Never prints the note. */
        @Override
        public String toString() {
            return "ExportedLegalHold[reason=" + reason + "]";
        }
    }

    // Retention

    /** Calculated, not stored: the same period the retention endpoint shows ({@link PatientRetentions#of}). */
    @Component
    @Order(700)
    static class RetentionSection implements PatientDataExportSection {

        private final PatientRepository patients;
        private final PatientRetentions retentions;
        private final PatientErasureRepository erasures;

        RetentionSection(PatientRepository patients, PatientRetentions retentions, PatientErasureRepository erasures) {
            this.patients = patients;
            this.retentions = retentions;
            this.erasures = erasures;
        }

        @Override
        public String name() {
            return "retention";
        }

        @Override
        public Set<String> tables() {
            return Set.of();
        }

        @Override
        public PatientRetentionDetails content(UUID patientId) {
            return retentions.of(patients.findById(patientId).orElseThrow(PatientExportSections::notFound));
        }

        /**
         * What the block froze, which is what the patient's retention was when it was blocked: their appointments are
         * hidden now, so a new calculation would miss the last one they attended. The date, the years and the day the
         * records could be deleted are the record's; the source is the records' or the admission's if nothing later
         * than them counted, and otherwise an appointment, the only other thing that can put the date later.
         */
        @Override
        public PatientRetentionDetails contentOfBlocked(UUID patientId) {
            PatientErasure erasure = erasures.findByPatientId(patientId).orElseThrow(PatientExportSections::notFound);
            PatientRetentionDetails visible =
                    retentions.of(patients.findBlockedById(patientId).orElseThrow(PatientExportSections::notFound));
            LastCareSource source = erasure.getLastCareDate().isAfter(visible.lastCareDate())
                    ? LastCareSource.APPOINTMENT_ATTENDED
                    : visible.lastCareSource();
            return new PatientRetentionDetails(
                    erasure.getLastCareDate(), source, erasure.getRetentionYears(), erasure.getEligibleFrom());
        }
    }
}
