package app.dentasoft.documents.internal;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedEntityId;
import app.dentasoft.audit.AuditedListRead;
import app.dentasoft.audit.AuditedRead;
import app.dentasoft.documents.DocumentCategory;
import app.dentasoft.documents.DocumentDeletionReason;
import app.dentasoft.documents.DocumentDetails;
import app.dentasoft.documents.DocumentScanStatus;
import app.dentasoft.documents.QuarantinedDocument;
import app.dentasoft.documents.persistence.Document;
import app.dentasoft.documents.persistence.DocumentRepository;
import app.dentasoft.patients.PatientsInUse;
import app.dentasoft.shared.CurrentUser;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The documents of a patient once uploaded (M05-T02, ADR 0033): their list, their deactivation with a reason, and the
 * quarantine of the clinic.
 *
 * <p>Clinical categories are only for {@code ODONTOLOGO} and {@code HIGIENISTA}, as the medical history; for anyone
 * else they do not exist. The administrator sees the quarantine of every category, without the name of the clinical
 * ones, and may deactivate what is in it.
 */
@Service
public class DocumentRecords {

    private static final String MEMBERS =
            "hasAnyRole('ADMIN_CLINICA', 'ODONTOLOGO', 'HIGIENISTA', 'RECEPCION', 'FACTURACION')";
    private static final String DEACTIVATORS = "hasAnyRole('ADMIN_CLINICA', 'ODONTOLOGO', 'HIGIENISTA', 'RECEPCION')";
    private static final String ADMIN = "hasRole('ADMIN_CLINICA')";

    private static final Set<String> CLINICAL_ROLES = Set.of("ROLE_ODONTOLOGO", "ROLE_HIGIENISTA");
    private static final String ADMIN_ROLE = "ROLE_ADMIN_CLINICA";

    private static final Set<DocumentScanStatus> QUARANTINE =
            Set.of(DocumentScanStatus.INFECTED, DocumentScanStatus.SCAN_FAILED);

    private final DocumentRepository documents;
    private final PatientsInUse patients;
    private final Clock clock;

    @Autowired
    DocumentRecords(DocumentRepository documents, PatientsInUse patients) {
        this(documents, patients, Clock.systemUTC());
    }

    DocumentRecords(DocumentRepository documents, PatientsInUse patients, Clock clock) {
        this.documents = documents;
        this.patients = patients;
        this.clock = clock;
    }

    /**
     * The patient's documents the user may see, newest first: not deactivated and not in quarantine, so clean or still
     * pending their scan. Only their data: the content of a pending one is never served.
     */
    @AuditedRead(AuditEntityType.PATIENT_DOCUMENTS)
    @PreAuthorize(MEMBERS)
    @Transactional(readOnly = true)
    public List<DocumentDetails> listOfPatient(@AuditedEntityId UUID patientId) {
        patients.require(patientId);
        List<DocumentCategory> categories = Arrays.stream(DocumentCategory.values())
                .filter(category -> !category.isClinical() || hasClinicalRole())
                .toList();
        return documents.findListed(patientId, categories).stream()
                .map(DocumentMapping::details)
                .toList();
    }

    /**
     * Deactivates a document of the patient with its reason: it leaves every list but the audit, and its content is
     * never served again; the row stays. {@code INFECTED} is the reason for one in quarantine, and the only one for it.
     *
     * @throws DocumentNotFoundException if the patient has no such document the user may see, or it is deactivated
     * @throws InvalidDeletionReasonException if the reason does not match whether it is in quarantine
     */
    @PreAuthorize(DEACTIVATORS)
    @Transactional
    public void deactivate(UUID patientId, UUID documentId, DocumentDeletionReason reason) {
        patients.require(patientId);
        Document document = documents
                .findForUpdate(documentId)
                .filter(found -> found.getPatientId().equals(patientId) && found.getDeletedAt() == null)
                .filter(this::mayDeactivate)
                .orElseThrow(DocumentNotFoundException::new);
        boolean quarantined = QUARANTINE.contains(document.getScanStatus());
        if (quarantined != (reason == DocumentDeletionReason.INFECTED)) {
            throw new InvalidDeletionReasonException();
        }
        document.deactivate(reason, CurrentUser.id().orElse(null), Instant.now(clock));
    }

    /** The clinic's documents in quarantine, newest first, deactivated ones too, so the administrator follows them. */
    @AuditedListRead(AuditEntityType.DOCUMENT_QUARANTINE)
    @PreAuthorize(ADMIN)
    @Transactional(readOnly = true)
    public List<QuarantinedDocument> quarantine() {
        return documents.findByScanStatusInOrderByCreatedAtDescIdDesc(QUARANTINE).stream()
                .map(DocumentRecords::quarantined)
                .toList();
    }

    /**
     * Clinical documents, the clinical roles only, except that the administrator may take one out of quarantine;
     * administrative ones, every role allowed to deactivate.
     */
    private boolean mayDeactivate(Document document) {
        if (!document.getCategory().isClinical()) {
            return true;
        }
        Set<String> roles = activeRoles();
        return roles.stream().anyMatch(CLINICAL_ROLES::contains)
                || (roles.contains(ADMIN_ROLE) && QUARANTINE.contains(document.getScanStatus()));
    }

    /** Whether the user has a clinical role in the active clinic: only then are clinical documents theirs to see. */
    static boolean hasClinicalRole() {
        return activeRoles().stream().anyMatch(CLINICAL_ROLES::contains);
    }

    /** The authorities of the request: {@code ActiveClinicFilter} adds one per role of the user in the clinic. */
    private static Set<String> activeRoles() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            return Set.of();
        }
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
    }

    private static QuarantinedDocument quarantined(Document document) {
        return new QuarantinedDocument(
                document.getId(),
                document.getPatientId(),
                document.getCategory(),
                document.getCategory().isClinical() ? null : document.getOriginalName(),
                document.getMediaType().mimeType(),
                document.getSizeBytes(),
                document.getScanStatus(),
                document.getScanSignature(),
                document.getScannedAt(),
                document.getCreatedAt(),
                document.getCreatedBy(),
                document.getDeletedAt(),
                document.getDeletionReason());
    }
}
