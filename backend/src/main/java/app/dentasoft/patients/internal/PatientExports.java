package app.dentasoft.patients.internal;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedEntityId;
import app.dentasoft.audit.AuditedRead;
import app.dentasoft.patients.LegalHoldReason;
import app.dentasoft.patients.PatientDataExportSection;
import app.dentasoft.patients.persistence.Patient;
import app.dentasoft.patients.persistence.PatientRepository;
import app.dentasoft.tenancy.TenantContext;
import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A patient's data export, for the right of access (M04-T05, ADR 0029): everything the clinic stores about them, in one
 * JSON document ({@code docs/operaciones/exportacion-datos-paciente.md}).
 *
 * <ul>
 *   <li>Only a user with {@code ADMIN_CLINICA} and also {@code ODONTOLOGO} or {@code HIGIENISTA}: the administrator
 *       reaches deactivated patients, and the clinical role may see health data. Nobody sees anything they could not
 *       already see.
 *   <li>Built in memory and returned: nothing is written to disk, object storage, the database or a cache.
 *   <li>Audited as a whole, with one {@link AuditEntityType#PATIENT_EXPORT} entry, denials included: the sections read
 *       through repositories, never through the audited reads of the module.
 * </ul>
 *
 * <p>Every module with data of a patient contributes a {@link PatientDataExportSection}; they are written in their
 * {@code @Order}, after the document's header.
 *
 * <p>A blocked patient (M04-T08, ADR 0039) is hidden from this export like from every other read. Only {@link
 * #exportBlocked}, the legal export, reaches them: the same document, built from each section's {@link
 * PatientDataExportSection#contentOfBlocked}.
 */
@Service
public class PatientExports {

    /** The version of the document's format: an incompatible change raises it. */
    public static final int FORMAT_VERSION = 1;

    /** The administrator, who reaches deactivated patients, with a clinical role, who may see health data. */
    private static final String EXPORTERS = "hasRole('ADMIN_CLINICA') and hasAnyRole('ODONTOLOGO', 'HIGIENISTA')";

    /** The legal export: the clinic's administrator alone, as it is the clinic's duty and not a clinical consultation. */
    private static final String LEGAL_EXPORTERS = "hasRole('ADMIN_CLINICA')";

    private final PatientRepository patients;
    private final List<PatientDataExportSection> sections;
    private final JdbcClient jdbc;

    PatientExports(PatientRepository patients, List<PatientDataExportSection> sections, JdbcClient jdbc) {
        Set<String> names = new HashSet<>(PatientExportDocument.HEADER);
        for (PatientDataExportSection section : sections) {
            if (!names.add(section.name())) {
                throw new IllegalStateException("Two fields of the patient export are called " + section.name());
            }
        }
        this.patients = patients;
        this.jdbc = jdbc;
        this.sections = List.copyOf(sections);
    }

    /**
     * Every piece of data of the patient, deactivated or not, read in one transaction.
     *
     * @throws PatientNotFoundException if the active clinic has no patient with {@code id}
     */
    @AuditedRead(AuditEntityType.PATIENT_EXPORT)
    @PreAuthorize(EXPORTERS)
    @Transactional(readOnly = true)
    public PatientExport export(@AuditedEntityId UUID id) {
        Patient patient = patients.findById(id).orElseThrow(PatientNotFoundException::new);
        Map<String, Object> content = new LinkedHashMap<>();
        for (PatientDataExportSection section : sections) {
            content.put(section.name(), section.content(id));
        }
        return document(patient, content);
    }

    /**
     * The legal export (M04-T08, S12): every piece of data of a patient who is <em>blocked</em> and not destroyed yet,
     * in the same document as {@link #export}. For a claim, a judicial proceeding or a request of an authority, which
     * the administrator must name ({@code reason}, from the closed list of legal holds).
     *
     * <p>Audited as an {@link AuditEntityType#BLOCKED_PATIENT_EXPORT}, denials included; never as a {@link
     * AuditEntityType#PATIENT_EXPORT}, so it cannot pass for a right-of-access export. The application cannot write
     * the details of an audit entry (V004), so {@code record_blocked_patient_export} (V030) adds one more about the
     * patient, with the subtype {@code BLOCKED_PATIENT_EXPORTED} and the reason's code.
     *
     * @param reason why the clinic needs the data: mandatory, one of the closed list of legal holds
     * @throws PatientNotFoundException if the active clinic has no blocked patient with {@code id}: they are in use or
     *     deactivated (the normal export has them), destroyed, or of another clinic
     */
    @AuditedRead(AuditEntityType.BLOCKED_PATIENT_EXPORT)
    @PreAuthorize(LEGAL_EXPORTERS)
    @Transactional
    public PatientExport exportBlocked(@AuditedEntityId UUID id, LegalHoldReason reason) {
        Patient patient = patients.findBlockedById(id).orElseThrow(PatientNotFoundException::new);
        // The reason goes in the audit log, written by the database (V030): the application cannot write details.
        jdbc.sql("SELECT record_blocked_patient_export(?, ?)")
                .params(id, reason.name())
                .query()
                .singleRow();
        Map<String, Object> content = new LinkedHashMap<>();
        for (PatientDataExportSection section : sections) {
            content.put(section.name(), section.contentOfBlocked(id));
        }
        return document(patient, content);
    }

    private static PatientExport document(Patient patient, Map<String, Object> content) {
        return new PatientExport(
                patient.getRecordNumber(),
                new PatientExportDocument(FORMAT_VERSION, Instant.now(), TenantContext.current(), content));
    }

    /** The document, and the patient's record number to name its file by: never by their name. */
    public record PatientExport(long recordNumber, PatientExportDocument document) {

        /** Never prints the document. */
        @Override
        public String toString() {
            return "PatientExport[recordNumber=" + recordNumber + "]";
        }
    }

    /** The JSON document: its header, then each section under its name. */
    @JsonPropertyOrder({"formatVersion", "generatedAt", "clinicId"})
    public static final class PatientExportDocument {

        /** The fields of the header, which no section may be called. */
        static final Set<String> HEADER = Set.of("formatVersion", "generatedAt", "clinicId");

        private final int formatVersion;
        private final Instant generatedAt;
        private final UUID clinicId;
        private final Map<String, Object> sections;

        PatientExportDocument(int formatVersion, Instant generatedAt, UUID clinicId, Map<String, Object> sections) {
            this.formatVersion = formatVersion;
            this.generatedAt = generatedAt;
            this.clinicId = clinicId;
            this.sections = Collections.unmodifiableMap(new LinkedHashMap<>(sections));
        }

        public int getFormatVersion() {
            return formatVersion;
        }

        public Instant getGeneratedAt() {
            return generatedAt;
        }

        public UUID getClinicId() {
            return clinicId;
        }

        /** Each section under its name, in order, as fields of the document itself. */
        @JsonAnyGetter
        public Map<String, Object> sections() {
            return sections;
        }

        /** Never prints the data: only the section names. */
        @Override
        public String toString() {
            return "PatientExportDocument[formatVersion=" + formatVersion + ", sections=" + sections.keySet() + "]";
        }
    }
}
