package app.dentasoft.patients.internal;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedListRead;
import app.dentasoft.patients.PatientAttendances;
import app.dentasoft.patients.PatientStorage;
import app.dentasoft.patients.internal.PatientRetentions.PatientRetentionDetails;
import app.dentasoft.patients.persistence.Patient;
import app.dentasoft.patients.persistence.PatientErasure;
import app.dentasoft.patients.persistence.PatientErasureRepository;
import app.dentasoft.patients.persistence.PatientLegalHoldRepository;
import app.dentasoft.patients.persistence.PatientRepository;
import app.dentasoft.patients.persistence.PatientStatusChange;
import app.dentasoft.patients.persistence.PatientStatusChangeRepository;
import app.dentasoft.shared.Logging;
import app.dentasoft.tenancy.ClinicRetention;
import app.dentasoft.tenancy.TenantContext;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The erasure of patients whose retention period has expired, in two phases (M04-T08, ADR 0039): an {@code
 * ADMIN_CLINICA} confirms which of them to block, and later which blocked ones to destroy. Nothing happens on its own.
 *
 * <p>A patient is eligible once their {@code eligibleFrom} has come, in use or deactivated, without an active legal
 * hold and without an appointment still to come. The database checks the dates again when the patient is blocked
 * (V030).
 */
@Service
public class PatientErasures {

    private static final Logger log = LoggerFactory.getLogger(PatientErasures.class);

    private static final String ADMIN = "hasRole('ADMIN_CLINICA')";

    private final PatientRepository patients;
    private final PatientErasureRepository erasures;
    private final PatientLegalHoldRepository holds;
    private final PatientStatusChangeRepository statusChanges;
    private final PatientRetentions retentions;
    private final List<PatientAttendances> attendances;
    private final PatientStorage storage;
    private final ClinicRetention clinic;
    private final JdbcClient jdbc;
    /** A transaction of its own for each withdrawal, after the destruction's has ended. */
    private final TransactionTemplate withdrawal;

    PatientErasures(
            PatientRepository patients,
            PatientErasureRepository erasures,
            PatientLegalHoldRepository holds,
            PatientStatusChangeRepository statusChanges,
            PatientRetentions retentions,
            List<PatientAttendances> attendances,
            PatientStorage storage,
            ClinicRetention clinic,
            JdbcClient jdbc,
            PlatformTransactionManager transactions) {
        this.patients = patients;
        this.erasures = erasures;
        this.holds = holds;
        this.statusChanges = statusChanges;
        this.retentions = retentions;
        this.attendances = attendances;
        this.storage = storage;
        this.clinic = clinic;
        this.jdbc = jdbc;
        this.withdrawal = new TransactionTemplate(transactions);
        this.withdrawal.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * The patients that may be blocked today, oldest record first, with whether they are still in use. The list is
     * audited as a read of the clinic's patients.
     */
    @AuditedListRead(AuditEntityType.PATIENT_ERASURE_CANDIDATES)
    @PreAuthorize(ADMIN)
    @Transactional(readOnly = true)
    public List<ErasureCandidate> candidates() {
        LocalDate today = retentions.today();
        // The last care is never before the admission: a patient admitted later cannot be due.
        Instant admittedBefore = today.minusYears(retentions.effectiveYears())
                .plusDays(1)
                .atStartOfDay(retentions.zone())
                .toInstant();
        List<Patient> admitted = patients.findAllByCreatedAtBeforeOrderByRecordNumber(admittedBefore);
        Set<UUID> held = holds.findPatientsWithActiveHold(
                admitted.stream().map(Patient::getId).toList());
        List<ErasureCandidate> candidates = new ArrayList<>();
        for (Patient patient : admitted) {
            if (held.contains(patient.getId())) {
                continue;
            }
            PatientRetentionDetails retention = retentions.of(patient);
            if (retention.eligibleFrom().isAfter(today) || hasUpcoming(patient.getId())) {
                continue;
            }
            candidates.add(new ErasureCandidate(
                    patient.getId(),
                    patient.getRecordNumber(),
                    patient.getGivenName(),
                    patient.getFamilyName(),
                    !patient.isDeleted(),
                    retention.lastCareDate(),
                    retention.retentionYears(),
                    retention.eligibleFrom()));
        }
        return candidates;
    }

    /**
     * Blocks the patients, all or none: each gets their record, is deactivated if they were in use, and disappears for
     * the clinic. Each must still be eligible now.
     *
     * @throws PatientNotFoundException if the active clinic has no such patient, or they are already blocked
     * @throws PatientNotEligibleException if one of them is not eligible
     */
    @PreAuthorize(ADMIN)
    @Transactional
    public List<ErasureRecord> block(Collection<UUID> patientIds) {
        LocalDate today = retentions.today();
        List<ErasureRecord> blocked = new ArrayList<>();
        // A fixed order, so two confirmations of the same patients lock them alike and never deadlock.
        for (UUID id : patientIds.stream().distinct().sorted().toList()) {
            // No appointment is given to them meanwhile (ADR 0043).
            patients.lockToTakeOutOfUse(id);
            Patient patient = patients.findByIdForUpdate(id).orElseThrow(PatientNotFoundException::new);
            PatientRetentionDetails retention = retentions.of(patient);
            if (retention.eligibleFrom().isAfter(today)
                    || holds.existsByPatientIdAndReleasedAtIsNull(id)
                    || hasUpcoming(id)) {
                throw new PatientNotEligibleException();
            }
            PatientErasure erasure = erasures.saveAndFlush(new PatientErasure(
                    id, retention.lastCareDate(), retention.retentionYears(), retention.eligibleFrom()));
            if (!patient.isDeleted()) {
                statusChanges.save(PatientStatusChange.retentionExpired(id, nextVersion(patient)));
            }
            patient.block(erasure.getBlockedAt());
            patients.flush();
            blocked.add(ErasureRecord.of(erasure));
        }
        return blocked;
    }

    /**
     * The blocked patients not destroyed yet, longest blocked first, with when each may be destroyed: identifiers and
     * dates, never personal data.
     */
    @AuditedListRead(AuditEntityType.PATIENT_ERASURE)
    @PreAuthorize(ADMIN)
    @Transactional(readOnly = true)
    public List<BlockedPatient> blocked() {
        List<PatientErasure> open = erasures.findAllByDestroyedAtIsNullOrderByBlockedAtAscIdAsc();
        Set<UUID> held = holds.findPatientsWithActiveHold(
                open.stream().map(PatientErasure::getPatientId).toList());
        OptionalInt months = clinic.erasureBlockingMonths();
        Instant now = Instant.now();
        return open.stream()
                .map(erasure -> {
                    // As destroy_patient adds the months: in the session's time zone, the JVM's (pgjdbc sends it).
                    Instant from = months.isPresent()
                            ? erasure.getBlockedAt()
                                    .atZone(ZoneId.systemDefault())
                                    .plusMonths(months.getAsInt())
                                    .toInstant()
                            : null;
                    boolean isHeld = held.contains(erasure.getPatientId());
                    return new BlockedPatient(
                            ErasureRecord.of(erasure), from, isHeld, from != null && !from.isAfter(now) && !isHeld);
                })
                .toList();
    }

    /**
     * Destroys the blocked patients, all or none: their rows go (V030's {@code destroy_patient}, which checks again the
     * blocking period and the legal holds), then their objects in the storage, and only their records stay, in the
     * database and in the storage (ADR 0039).
     *
     * <p>In one transaction for the whole batch, and in this order: every patient's rows, then every record of the
     * destruction in the storage, and the objects under {@code {clinic}/patients/{patient}/} last of all. A failure at
     * any step, or at the commit, rolls the database back and withdraws the records this attempt stored, so nobody is
     * left half destroyed and the administrator repeats the confirmation: deleting what is not there is not an error.
     * Only a failed deletion can have deleted a file of a patient who stays blocked (ADR 0039).
     *
     * @throws PatientNotFoundException if the active clinic has no such blocked patient, or they were destroyed
     * @throws PatientNotDestroyableException if one of them cannot be destroyed yet
     * @throws RuntimeException if the storage fails; nothing is destroyed
     */
    @PreAuthorize(ADMIN)
    @Transactional
    public List<ErasureRecord> destroy(Collection<UUID> patientIds) {
        // The database first, for the whole batch: a refusal changes nothing anywhere.
        List<PatientErasure> erasures = new ArrayList<>();
        for (UUID id : patientIds.stream().distinct().sorted().toList()) {
            try {
                jdbc.sql("SELECT destroy_patient(?)").param(id).query().singleRow();
            } catch (DataAccessException e) {
                throw translated(e);
            }
            erasures.add(this.erasures.findByPatientId(id).orElseThrow());
        }
        // Then the records, and the objects last of all: a failure before the deletions loses no file, and the
        // transaction gives every row back. If it rolls back, here or when it commits, the records this attempt stored
        // go too: a patient who stays blocked must have no record a reapplication after a restore could apply (ADR
        // 0039).
        List<PatientErasure> stored = new ArrayList<>();
        UUID clinicId = TenantContext.current();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                afterDestruction(status, clinicId, stored);
            }
        });
        for (PatientErasure erasure : erasures) {
            // Before storing it: the storage may keep a record and still fail, if its answer is lost.
            stored.add(erasure);
            inStorage(erasure, () -> storage.storeDestruction(destruction(erasure)));
        }
        for (PatientErasure erasure : erasures) {
            inStorage(erasure, () -> storage.deleteAllOf(erasure.getPatientId()));
        }
        return erasures.stream().map(ErasureRecord::of).toList();
    }

    /**
     * Once the transaction of a destruction ends: if it rolled back, the records it stored are withdrawn, each one even
     * if another fails, and a record that stays is named in the log to be deleted by hand. If the database could not
     * say whether it committed, nothing is withdrawn: the log names the records to check. Never throws, because Spring
     * would log the exception whole.
     */
    private void afterDestruction(int status, UUID clinicId, List<PatientErasure> stored) {
        if (status == TransactionSynchronization.STATUS_COMMITTED) {
            return;
        }
        for (PatientErasure erasure : stored) {
            String key = clinicId + "/erasures/" + erasure.getId() + ".json";
            if (status != TransactionSynchronization.STATUS_ROLLED_BACK) {
                log.error(
                        "The destruction of patient {} (erasure {}) may not have committed: check whether {} must be"
                                + " deleted by hand",
                        erasure.getPatientId(),
                        erasure.getId(),
                        key);
                continue;
            }
            try {
                TenantContext.runAs(clinicId, () -> withdrawal.executeWithoutResult(tx -> withdraw(erasure)));
            } catch (RuntimeException e) {
                log.error(
                        "The record of erasure {} (patient {}) could not be withdrawn after its destruction rolled"
                                + " back: delete {} by hand",
                        erasure.getId(),
                        erasure.getPatientId(),
                        key,
                        Logging.redacted(e));
            }
        }
    }

    /**
     * Withdraws the record while holding the lock destroy_patient takes on the patient (V030): another confirmation of
     * the same patient waits for it, and one that destroyed the patient and committed meanwhile has left no blocked
     * patient to lock, so its record, under the same key, stays.
     */
    private void withdraw(PatientErasure erasure) {
        boolean stillBlocked = !jdbc.sql("SELECT 1 FROM patient WHERE id = ? AND blocked_at IS NOT NULL FOR UPDATE")
                .param(erasure.getPatientId())
                .query()
                .listOfRows()
                .isEmpty();
        if (stillBlocked) {
            storage.withdrawDestruction(erasure.getId());
        }
    }

    private static PatientStorage.Destruction destruction(PatientErasure erasure) {
        return new PatientStorage.Destruction(
                erasure.getId(),
                erasure.getPatientId(),
                erasure.getLegalBasis(),
                erasure.getLastCareDate(),
                erasure.getRetentionYears(),
                erasure.getEligibleFrom(),
                erasure.getBlockedAt(),
                erasure.getBlockedBy(),
                Objects.requireNonNull(erasure.getBlockingMonths()),
                Objects.requireNonNull(erasure.getDestroyedAt()),
                Objects.requireNonNull(erasure.getDestroyedBy()));
    }

    /** One step in the storage for a patient whose destruction {@code destroy_patient} just completed. */
    private static void inStorage(PatientErasure erasure, Runnable step) {
        try {
            step.run();
        } catch (RuntimeException e) {
            // Identifiers only: what the exception says may name the storage's answer.
            log.error(
                    "The storage of patient {} (erasure {}) could not be erased: nothing is destroyed",
                    erasure.getPatientId(),
                    erasure.getId(),
                    Logging.redacted(e));
            throw e;
        }
    }

    /** destroy_patient's refusals (V030): no such blocked patient, or not yet. */
    private static RuntimeException translated(DataAccessException e) {
        String state =
                NestedExceptionUtils.getMostSpecificCause(e) instanceof SQLException sql ? sql.getSQLState() : null;
        if ("P0002".equals(state)) {
            return new PatientNotFoundException();
        }
        if ("55000".equals(state)) {
            return new PatientNotDestroyableException();
        }
        return e;
    }

    private boolean hasUpcoming(UUID patientId) {
        return attendances.stream().anyMatch(attendance -> attendance.hasUpcoming(patientId));
    }

    /** The version the block leaves: Hibernate adds one to the patient's version when it flushes. */
    private static long nextVersion(Patient patient) {
        Long version = patient.getVersion();
        if (version == null) {
            throw new IllegalStateException("A stored patient always has a version");
        }
        return version + 1;
    }

    /**
     * A patient whose retention period has expired, who may be blocked.
     *
     * @param active whether the patient is still in use: blocking them also deactivates them
     */
    public record ErasureCandidate(
            UUID patientId,
            long recordNumber,
            String givenName,
            String familyName,
            boolean active,
            LocalDate lastCareDate,
            int retentionYears,
            LocalDate eligibleFrom) {

        /** Never prints the names nor the dates. */
        @Override
        public String toString() {
            return "ErasureCandidate[patientId=" + patientId + "]";
        }
    }

    /**
     * A blocked patient, not destroyed yet.
     *
     * @param destroyableFrom when the clinic's blocking period ends; {@code null} while the clinic has not set it
     * @param held whether an active legal hold keeps the patient
     * @param destroyable whether an administrator may destroy them now
     */
    public record BlockedPatient(
            ErasureRecord erasure, @Nullable Instant destroyableFrom, boolean held, boolean destroyable) {}

    /** The record of a blocked patient, or of a destroyed one: identifiers and dates, never personal data. */
    public record ErasureRecord(
            UUID id,
            UUID patientId,
            String legalBasis,
            LocalDate lastCareDate,
            int retentionYears,
            LocalDate eligibleFrom,
            Instant blockedAt,
            UUID blockedBy,
            @Nullable Integer blockingMonths,
            @Nullable Instant destroyedAt,
            @Nullable UUID destroyedBy) {

        static ErasureRecord of(PatientErasure erasure) {
            return new ErasureRecord(
                    erasure.getId(),
                    erasure.getPatientId(),
                    erasure.getLegalBasis(),
                    erasure.getLastCareDate(),
                    erasure.getRetentionYears(),
                    erasure.getEligibleFrom(),
                    erasure.getBlockedAt(),
                    erasure.getBlockedBy(),
                    erasure.getBlockingMonths(),
                    erasure.getDestroyedAt(),
                    erasure.getDestroyedBy());
        }
    }
}
