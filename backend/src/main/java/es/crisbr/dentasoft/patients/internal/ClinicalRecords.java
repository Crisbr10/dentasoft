package es.crisbr.dentasoft.patients.internal;

import es.crisbr.dentasoft.audit.AuditEntityType;
import es.crisbr.dentasoft.audit.AuditedEntityId;
import es.crisbr.dentasoft.audit.AuditedRead;
import es.crisbr.dentasoft.patients.AllergyAlert;
import es.crisbr.dentasoft.patients.AllergyAlert.AlertedAllergy;
import es.crisbr.dentasoft.patients.AllergyAlerts;
import es.crisbr.dentasoft.patients.AllergySeverity;
import es.crisbr.dentasoft.patients.AllergyStatus;
import es.crisbr.dentasoft.patients.AllergyWithdrawalReason;
import es.crisbr.dentasoft.patients.persistence.Allergy;
import es.crisbr.dentasoft.patients.persistence.AllergyRepository;
import es.crisbr.dentasoft.patients.persistence.AllergyVersion;
import es.crisbr.dentasoft.patients.persistence.AllergyVersionRepository;
import es.crisbr.dentasoft.patients.persistence.ClinicalChange;
import es.crisbr.dentasoft.patients.persistence.ClinicalHistoryRecorder;
import es.crisbr.dentasoft.patients.persistence.MedicalHistory;
import es.crisbr.dentasoft.patients.persistence.MedicalHistoryRepository;
import es.crisbr.dentasoft.patients.persistence.MedicalHistoryVersion;
import es.crisbr.dentasoft.patients.persistence.MedicalHistoryVersionRepository;
import es.crisbr.dentasoft.patients.persistence.Patient;
import es.crisbr.dentasoft.patients.persistence.PatientRepository;
import es.crisbr.dentasoft.shared.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The clinical data of the active clinic's patients (M04-T03): their medical history and their allergies, with the
 * history of every change. Only {@code ODONTOLOGO} and {@code HIGIENISTA} read or change it; a user who has only {@code
 * ADMIN_CLINICA}, {@code RECEPCION} or {@code FACTURACION} gets nothing.
 *
 * <p>Clinical data is never overwritten: every change stores a copy of the version it leaves ({@link
 * ClinicalHistoryRecorder}), and allergies are withdrawn with a reason, never deleted. An allergy's substance never
 * changes: one recorded by mistake is withdrawn as {@link AllergyWithdrawalReason#ENTERED_IN_ERROR} and recorded again.
 *
 * <p>"No known allergies" is a practitioner's explicit confirmation, never the absence of records ({@link
 * AllergyStatus}). Recording an allergy cancels it; it cannot be confirmed while the patient has allergies in use; and
 * withdrawing the last allergy leaves the status {@link AllergyStatus#UNKNOWN}.
 *
 * <p>Every change first locks the patient's row, and only then reads or changes their history and allergies: changes of
 * one patient's clinical data run one after the other, always locking in the same order, so they never deadlock, and a
 * confirmation and a new allergy can never both be stored. Edits also carry the version the client read: a stale one is
 * a 409.
 */
@Service
public class ClinicalRecords implements AllergyAlerts {

    /** Who reads and changes a patient's clinical data. */
    private static final String CLINICAL = "hasAnyRole('ODONTOLOGO', 'HIGIENISTA')";

    private final PatientRepository patients;
    private final MedicalHistoryRepository histories;
    private final AllergyRepository allergies;
    private final MedicalHistoryVersionRepository historyVersions;
    private final AllergyVersionRepository allergyVersions;
    private final ClinicalHistoryRecorder recorder;

    ClinicalRecords(
            PatientRepository patients,
            MedicalHistoryRepository histories,
            AllergyRepository allergies,
            MedicalHistoryVersionRepository historyVersions,
            AllergyVersionRepository allergyVersions,
            ClinicalHistoryRecorder recorder) {
        this.patients = patients;
        this.histories = histories;
        this.allergies = allergies;
        this.historyVersions = historyVersions;
        this.allergyVersions = allergyVersions;
        this.recorder = recorder;
    }

    /**
     * The patient's medical history, if any, their allergies in use and their allergy status.
     *
     * @throws PatientNotFoundException if the active clinic has no patient in use with {@code patientId}
     */
    @AuditedRead(AuditEntityType.PATIENT_CLINICAL)
    @PreAuthorize(CLINICAL)
    @Transactional(readOnly = true)
    public PatientClinicalDetails getClinical(@AuditedEntityId UUID patientId) {
        Patient patient = find(patientId);
        MedicalHistory history =
                histories.findByPatientIdAndDeletedAtIsNull(patient.getId()).orElse(null);
        List<Allergy> inUse = allergies.findAllByPatientIdAndDeletedAtIsNullOrderById(patient.getId());
        return new PatientClinicalDetails(
                patient.getId(),
                statusOf(history, inUse),
                history == null ? null : MedicalHistoryDetails.of(history),
                inUse.stream().map(AllergyDetails::of).toList());
    }

    /**
     * Every version of the patient's medical history and of each of their allergies, withdrawn ones included, oldest
     * first, with who made each change and when.
     *
     * @throws PatientNotFoundException if the active clinic has no patient in use with {@code patientId}
     */
    @AuditedRead(AuditEntityType.PATIENT_CLINICAL_HISTORY)
    @PreAuthorize(CLINICAL)
    @Transactional(readOnly = true)
    public ClinicalHistory getHistory(@AuditedEntityId UUID patientId) {
        Patient patient = find(patientId);
        List<MedicalHistoryVersionDetails> historyVersionList = histories
                .findByPatientIdAndDeletedAtIsNull(patient.getId())
                .map(history -> historyVersions.findAllByMedicalHistoryIdOrderByRecordVersion(history.getId()))
                .orElse(List.of())
                .stream()
                .map(MedicalHistoryVersionDetails::of)
                .toList();
        List<AllergyVersionDetails> allergyVersionList = allergyVersions.findAllOfPatient(patient.getId()).stream()
                .map(AllergyVersionDetails::of)
                .toList();
        return new ClinicalHistory(patient.getId(), historyVersionList, allergyVersionList);
    }

    @Override
    @AuditedRead(AuditEntityType.ALLERGY_ALERT)
    @PreAuthorize(CLINICAL)
    @Transactional(readOnly = true)
    public AllergyAlert forPatient(@AuditedEntityId UUID patientId) {
        Patient patient = find(patientId);
        MedicalHistory history =
                histories.findByPatientIdAndDeletedAtIsNull(patient.getId()).orElse(null);
        List<Allergy> inUse = allergies.findAllByPatientIdAndDeletedAtIsNullOrderById(patient.getId());
        return new AllergyAlert(
                patient.getId(),
                statusOf(history, inUse),
                inUse.stream()
                        .filter(allergy -> allergy.getSeverity().isAlerted())
                        .map(allergy ->
                                new AlertedAllergy(allergy.getId(), allergy.getSubstance(), allergy.getSeverity()))
                        .toList());
    }

    /**
     * Records the patient's medical history, or replaces it.
     *
     * @param version {@code null} to record the first one; the version the client read to replace it
     * @throws PatientNotFoundException if the active clinic has no patient in use with {@code patientId}
     * @throws ClinicalVersionConflictException if the history changed since the client read {@code version}, or it
     *     exists and {@code version} is {@code null}, or it does not and {@code version} is not
     */
    @PreAuthorize(CLINICAL)
    @Transactional
    public MedicalHistoryDetails saveMedicalHistory(UUID patientId, MedicalHistoryData data, @Nullable Long version) {
        Patient patient = lockInUse(patientId);
        MedicalHistory history =
                histories.findByPatientIdAndDeletedAtIsNull(patient.getId()).orElse(null);
        if (history == null) {
            if (version != null) {
                throw new ClinicalVersionConflictException();
            }
            history = new MedicalHistory(patient.getId());
            apply(history, data);
            return MedicalHistoryDetails.of(recorder.record(history, ClinicalChange.CREATED));
        }
        requireVersion(history.getVersion(), version);
        if (Objects.equals(history.getConditions(), data.conditions())
                && Objects.equals(history.getMedications(), data.medications())
                && Objects.equals(history.getNotes(), data.notes())) {
            return MedicalHistoryDetails.of(history);
        }
        apply(history, data);
        return MedicalHistoryDetails.of(record(history, ClinicalChange.UPDATED));
    }

    /**
     * Records that a practitioner, the signed-in user, checked that the patient has no known allergies. Confirming
     * again records who did and when.
     *
     * @throws PatientNotFoundException if the active clinic has no patient in use with {@code patientId}
     * @throws AllergiesInUseException if the patient has allergies in use
     */
    @PreAuthorize(CLINICAL)
    @Transactional
    public MedicalHistoryDetails confirmNoKnownAllergies(UUID patientId) {
        Patient patient = lockInUse(patientId);
        if (allergies.existsByPatientIdAndDeletedAtIsNull(patient.getId())) {
            throw new AllergiesInUseException();
        }
        UUID user = CurrentUser.id().orElseThrow(() -> new IllegalStateException("No signed-in user"));
        MedicalHistory history =
                histories.findByPatientIdAndDeletedAtIsNull(patient.getId()).orElse(null);
        if (history == null) {
            history = new MedicalHistory(patient.getId());
            history.confirmNoKnownAllergies(Instant.now(), user);
            return MedicalHistoryDetails.of(recorder.record(history, ClinicalChange.CREATED));
        }
        history.confirmNoKnownAllergies(Instant.now(), user);
        return MedicalHistoryDetails.of(record(history, ClinicalChange.UPDATED));
    }

    /**
     * Records an allergy of the patient. A confirmation that they had no known allergies no longer holds: it is
     * cancelled, and that change is recorded in their medical history's history too.
     *
     * @throws PatientNotFoundException if the active clinic has no patient in use with {@code patientId}
     */
    @PreAuthorize(CLINICAL)
    @Transactional
    public AllergyDetails addAllergy(UUID patientId, AllergyData data) {
        Patient patient = lockInUse(patientId);
        histories
                .findByPatientIdAndDeletedAtIsNull(patient.getId())
                .filter(MedicalHistory::isNoKnownAllergiesConfirmed)
                .ifPresent(history -> {
                    history.clearNoKnownAllergies();
                    record(history, ClinicalChange.UPDATED);
                });
        Allergy allergy = new Allergy(patient.getId(), data.substance(), data.severity());
        allergy.setNotes(data.notes());
        return AllergyDetails.of(recorder.record(allergy, ClinicalChange.CREATED, null));
    }

    /**
     * Changes the severity and the notes of an allergy in use. Its substance never changes.
     *
     * @throws PatientNotFoundException if the active clinic has no patient in use with {@code patientId}
     * @throws AllergyNotFoundException if the patient has no allergy in use with {@code allergyId}
     * @throws ClinicalVersionConflictException if the allergy changed since the client read {@code version}
     */
    @PreAuthorize(CLINICAL)
    @Transactional
    public AllergyDetails updateAllergy(UUID patientId, UUID allergyId, AllergyChange data, long version) {
        Patient patient = lockInUse(patientId);
        Allergy allergy = findInUse(patient, allergyId);
        requireVersion(allergy.getVersion(), version);
        if (allergy.getSeverity() == data.severity() && Objects.equals(allergy.getNotes(), data.notes())) {
            return AllergyDetails.of(allergy);
        }
        allergy.setSeverity(data.severity());
        allergy.setNotes(data.notes());
        return AllergyDetails.of(record(allergy, ClinicalChange.UPDATED, null));
    }

    /**
     * Withdraws an allergy in use, with its reason: it stays stored, soft-deleted, and the withdrawal is in its history.
     * Withdrawing the last one leaves the patient's allergy status unknown, never "no known allergies".
     *
     * @throws PatientNotFoundException if the active clinic has no patient in use with {@code patientId}
     * @throws AllergyNotFoundException if the patient has no allergy in use with {@code allergyId}
     * @throws ClinicalVersionConflictException if the allergy changed since the client read {@code version}
     */
    @PreAuthorize(CLINICAL)
    @Transactional
    public void withdrawAllergy(UUID patientId, UUID allergyId, AllergyWithdrawalReason reason, long version) {
        Patient patient = lockInUse(patientId);
        Allergy allergy = findInUse(patient, allergyId);
        requireVersion(allergy.getVersion(), version);
        allergy.markDeleted(Instant.now());
        record(allergy, ClinicalChange.WITHDRAWN, reason);
    }

    private static AllergyStatus statusOf(@Nullable MedicalHistory history, List<Allergy> inUse) {
        if (!inUse.isEmpty()) {
            return AllergyStatus.ALLERGIES;
        }
        if (history != null && history.isNoKnownAllergiesConfirmed()) {
            return AllergyStatus.NO_KNOWN_ALLERGIES;
        }
        return AllergyStatus.UNKNOWN;
    }

    private static void apply(MedicalHistory history, MedicalHistoryData data) {
        history.setConditions(data.conditions());
        history.setMedications(data.medications());
        history.setNotes(data.notes());
    }

    private static void requireVersion(@Nullable Long current, @Nullable Long read) {
        if (current == null || !current.equals(read)) {
            throw new ClinicalVersionConflictException();
        }
    }

    private MedicalHistory record(MedicalHistory history, ClinicalChange change) {
        try {
            return recorder.record(history, change);
        } catch (OptimisticLockingFailureException concurrentChange) {
            throw new ClinicalVersionConflictException();
        }
    }

    private Allergy record(Allergy allergy, ClinicalChange change, @Nullable AllergyWithdrawalReason reason) {
        try {
            return recorder.record(allergy, change, reason);
        } catch (OptimisticLockingFailureException concurrentChange) {
            throw new ClinicalVersionConflictException();
        }
    }

    /**
     * The patient, if in use. Hibernate only finds the active clinic's patients: another clinic's id is not found
     * either. A deactivated patient is not found by anyone here, not even {@code ADMIN_CLINICA}: their clinical data are
     * reached only through the export (ADR 0029).
     */
    private Patient find(UUID patientId) {
        return patients.findById(patientId)
                .filter(patient -> !patient.isDeleted())
                .orElseThrow(PatientNotFoundException::new);
    }

    /**
     * The patient, locked until the transaction ends: always the first lock of a change of their clinical data. A
     * soft-deleted patient's clinical data is not changed.
     */
    private Patient lockInUse(UUID patientId) {
        Patient patient = patients.findByIdForUpdate(patientId).orElseThrow(PatientNotFoundException::new);
        if (patient.isDeleted()) {
            throw new PatientNotFoundException();
        }
        return patient;
    }

    private Allergy findInUse(Patient patient, UUID allergyId) {
        return allergies
                .findByIdAndPatientId(allergyId, patient.getId())
                .filter(allergy -> !allergy.isDeleted())
                .orElseThrow(AllergyNotFoundException::new);
    }

    /** A medical history to record, already validated by the API. */
    public record MedicalHistoryData(
            @Nullable String conditions,
            @Nullable String medications,
            @Nullable String notes) {

        /** Never prints clinical data. */
        @Override
        public String toString() {
            return "MedicalHistoryData[]";
        }
    }

    /** A new allergy, already validated by the API. */
    public record AllergyData(
            String substance,
            AllergySeverity severity,
            @Nullable String notes) {

        /** Never prints clinical data. */
        @Override
        public String toString() {
            return "AllergyData[severity=" + severity + "]";
        }
    }

    /** What may change of an allergy: never its substance. */
    public record AllergyChange(
            AllergySeverity severity, @Nullable String notes) {

        /** Never prints clinical data. */
        @Override
        public String toString() {
            return "AllergyChange[severity=" + severity + "]";
        }
    }

    /** The clinical data of a patient: their allergy status, their medical history, if any, and their allergies. */
    public record PatientClinicalDetails(
            UUID patientId,
            AllergyStatus allergyStatus,
            @Nullable MedicalHistoryDetails medicalHistory,
            List<AllergyDetails> allergies) {

        /** Never prints clinical data. */
        @Override
        public String toString() {
            return "PatientClinicalDetails[patientId=" + patientId + "]";
        }
    }

    /**
     * A patient's medical history, decrypted.
     *
     * @param noKnownAllergiesConfirmedAt when a practitioner confirmed the patient has no known allergies; {@code null}
     *     if nobody did, or an allergy was recorded since
     * @param noKnownAllergiesConfirmedBy the user who confirmed it
     */
    public record MedicalHistoryDetails(
            UUID id,
            @Nullable String conditions,
            @Nullable String medications,
            @Nullable String notes,
            @Nullable Instant noKnownAllergiesConfirmedAt,
            @Nullable UUID noKnownAllergiesConfirmedBy,
            long version) {

        static MedicalHistoryDetails of(MedicalHistory history) {
            return new MedicalHistoryDetails(
                    history.getId(),
                    history.getConditions(),
                    history.getMedications(),
                    history.getNotes(),
                    history.getNoKnownAllergiesConfirmedAt(),
                    history.getNoKnownAllergiesConfirmedBy(),
                    history.getVersion());
        }

        /** Never prints clinical data. */
        @Override
        public String toString() {
            return "MedicalHistoryDetails[id=" + id + "]";
        }
    }

    /** One allergy of a patient, decrypted. */
    public record AllergyDetails(
            UUID id,
            String substance,
            AllergySeverity severity,
            @Nullable String notes,
            long version) {

        static AllergyDetails of(Allergy allergy) {
            return new AllergyDetails(
                    allergy.getId(),
                    allergy.getSubstance(),
                    allergy.getSeverity(),
                    allergy.getNotes(),
                    allergy.getVersion());
        }

        /** Never prints clinical data. */
        @Override
        public String toString() {
            return "AllergyDetails[id=" + id + ", severity=" + severity + "]";
        }
    }

    /** The history of changes of a patient's clinical data, oldest first. */
    public record ClinicalHistory(
            UUID patientId, List<MedicalHistoryVersionDetails> medicalHistory, List<AllergyVersionDetails> allergies) {

        /** Never prints clinical data. */
        @Override
        public String toString() {
            return "ClinicalHistory[patientId=" + patientId + "]";
        }
    }

    /**
     * One version of a patient's medical history, decrypted.
     *
     * @param recordedAt when the change was made
     * @param recordedBy who made it
     */
    public record MedicalHistoryVersionDetails(
            long version,
            ClinicalChange change,
            @Nullable String conditions,
            @Nullable String medications,
            @Nullable String notes,
            @Nullable Instant noKnownAllergiesConfirmedAt,
            @Nullable UUID noKnownAllergiesConfirmedBy,
            Instant recordedAt,
            @Nullable UUID recordedBy) {

        static MedicalHistoryVersionDetails of(MedicalHistoryVersion copy) {
            return new MedicalHistoryVersionDetails(
                    copy.getRecordVersion(),
                    copy.getChange(),
                    copy.getConditions(),
                    copy.getMedications(),
                    copy.getNotes(),
                    copy.getNoKnownAllergiesConfirmedAt(),
                    copy.getNoKnownAllergiesConfirmedBy(),
                    copy.getCreatedAt(),
                    copy.getCreatedBy());
        }

        /** Never prints clinical data. */
        @Override
        public String toString() {
            return "MedicalHistoryVersionDetails[version=" + version + ", change=" + change + "]";
        }
    }

    /**
     * One version of an allergy, decrypted.
     *
     * @param withdrawalReason why it was withdrawn, for {@link ClinicalChange#WITHDRAWN} only
     * @param recordedAt when the change was made
     * @param recordedBy who made it
     */
    public record AllergyVersionDetails(
            UUID allergyId,
            long version,
            ClinicalChange change,
            String substance,
            AllergySeverity severity,
            @Nullable String notes,
            @Nullable AllergyWithdrawalReason withdrawalReason,
            Instant recordedAt,
            @Nullable UUID recordedBy) {

        static AllergyVersionDetails of(AllergyVersion copy) {
            return new AllergyVersionDetails(
                    copy.getAllergyId(),
                    copy.getRecordVersion(),
                    copy.getChange(),
                    copy.getSubstance(),
                    copy.getSeverity(),
                    copy.getNotes(),
                    copy.getWithdrawalReason(),
                    copy.getCreatedAt(),
                    copy.getCreatedBy());
        }

        /** Never prints clinical data. */
        @Override
        public String toString() {
            return "AllergyVersionDetails[allergyId=" + allergyId + ", version=" + version + ", change=" + change + "]";
        }
    }
}
