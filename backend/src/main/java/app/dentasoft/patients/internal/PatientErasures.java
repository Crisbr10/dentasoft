package app.dentasoft.patients.internal;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedListRead;
import app.dentasoft.patients.PatientAttendances;
import app.dentasoft.patients.internal.PatientRetentions.PatientRetentionDetails;
import app.dentasoft.patients.persistence.Patient;
import app.dentasoft.patients.persistence.PatientErasure;
import app.dentasoft.patients.persistence.PatientErasureRepository;
import app.dentasoft.patients.persistence.PatientLegalHoldRepository;
import app.dentasoft.patients.persistence.PatientRepository;
import app.dentasoft.patients.persistence.PatientStatusChange;
import app.dentasoft.patients.persistence.PatientStatusChangeRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    private static final String ADMIN = "hasRole('ADMIN_CLINICA')";

    private final PatientRepository patients;
    private final PatientErasureRepository erasures;
    private final PatientLegalHoldRepository holds;
    private final PatientStatusChangeRepository statusChanges;
    private final PatientRetentions retentions;
    private final List<PatientAttendances> attendances;

    PatientErasures(
            PatientRepository patients,
            PatientErasureRepository erasures,
            PatientLegalHoldRepository holds,
            PatientStatusChangeRepository statusChanges,
            PatientRetentions retentions,
            List<PatientAttendances> attendances) {
        this.patients = patients;
        this.erasures = erasures;
        this.holds = holds;
        this.statusChanges = statusChanges;
        this.retentions = retentions;
        this.attendances = attendances;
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
