package app.dentasoft.patients.internal;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedEntityId;
import app.dentasoft.audit.AuditedRead;
import app.dentasoft.patients.LegalHoldReason;
import app.dentasoft.patients.persistence.PatientErasureRepository;
import app.dentasoft.patients.persistence.PatientLegalHold;
import app.dentasoft.patients.persistence.PatientLegalHoldRepository;
import app.dentasoft.patients.persistence.PatientRepository;
import app.dentasoft.shared.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Legal holds on patients (M04-T08, ADR 0039): a claim, a judicial proceeding or an authority's request that keeps a
 * patient from being blocked or destroyed while it is active. Only {@code ADMIN_CLINICA}, for patients in use,
 * deactivated or blocked but not yet destroyed: a hold placed on a blocked patient stops their destruction.
 */
@Service
public class LegalHolds {

    private static final String ADMIN = "hasRole('ADMIN_CLINICA')";

    private final PatientLegalHoldRepository holds;
    private final PatientRepository patients;
    private final PatientErasureRepository erasures;

    LegalHolds(PatientLegalHoldRepository holds, PatientRepository patients, PatientErasureRepository erasures) {
        this.holds = holds;
        this.patients = patients;
        this.erasures = erasures;
    }

    /**
     * Every hold of the patient, active or released, oldest first.
     *
     * @throws PatientNotFoundException if the active clinic has no such patient, or they were destroyed
     */
    @AuditedRead(AuditEntityType.PATIENT_LEGAL_HOLD)
    @PreAuthorize(ADMIN)
    @Transactional(readOnly = true)
    public List<LegalHoldDetails> list(@AuditedEntityId UUID patientId) {
        requirePatient(patientId);
        return holds.findAllByPatientIdOrderByCreatedAtAscIdAsc(patientId).stream()
                .map(LegalHoldDetails::of)
                .toList();
    }

    /**
     * Places a hold on the patient.
     *
     * @throws PatientNotFoundException if the active clinic has no such patient, or they were destroyed
     */
    @PreAuthorize(ADMIN)
    @Transactional
    public LegalHoldDetails place(UUID patientId, LegalHoldReason reason, String note) {
        requirePatient(patientId);
        return LegalHoldDetails.of(holds.saveAndFlush(new PatientLegalHold(patientId, reason, note)));
    }

    /**
     * Releases an active hold of the patient.
     *
     * @throws LegalHoldNotFoundException if the patient has no hold with {@code holdId}
     * @throws LegalHoldReleasedException if it was already released
     */
    @PreAuthorize(ADMIN)
    @Transactional
    public LegalHoldDetails release(UUID patientId, UUID holdId) {
        requirePatient(patientId);
        PatientLegalHold hold = holds.findById(holdId)
                .filter(found -> found.getPatientId().equals(patientId))
                .orElseThrow(LegalHoldNotFoundException::new);
        if (!hold.isActive()) {
            throw new LegalHoldReleasedException();
        }
        hold.release(Instant.now(), CurrentUser.id().orElseThrow());
        holds.flush();
        return LegalHoldDetails.of(hold);
    }

    /** A patient the application sees, or a blocked one whose record says they are not destroyed yet. */
    private void requirePatient(UUID patientId) {
        if (patients.existsById(patientId)) {
            return;
        }
        erasures.findByPatientId(patientId)
                .filter(erasure -> !erasure.isDestroyed())
                .orElseThrow(PatientNotFoundException::new);
    }

    /**
     * A legal hold. Who placed it and when are {@code createdBy} and {@code createdAt}.
     *
     * @param note the hold's details, as written by the clinic
     */
    public record LegalHoldDetails(
            UUID id,
            LegalHoldReason reason,
            String note,
            Instant createdAt,
            @Nullable UUID createdBy,
            @Nullable Instant releasedAt,
            @Nullable UUID releasedBy) {

        static LegalHoldDetails of(PatientLegalHold hold) {
            return new LegalHoldDetails(
                    hold.getId(),
                    hold.getReason(),
                    hold.getNote(),
                    hold.getCreatedAt(),
                    hold.getCreatedBy(),
                    hold.getReleasedAt(),
                    hold.getReleasedBy());
        }

        /** Never prints the note. */
        @Override
        public String toString() {
            return "LegalHoldDetails[id=" + id + ", reason=" + reason + "]";
        }
    }
}
