package es.crisbr.dentasoft.patients.internal;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import es.crisbr.dentasoft.audit.AuditEntityType;
import es.crisbr.dentasoft.audit.AuditedEntityId;
import es.crisbr.dentasoft.audit.AuditedRead;
import es.crisbr.dentasoft.patients.PatientDataExportSection;
import es.crisbr.dentasoft.patients.persistence.Patient;
import es.crisbr.dentasoft.patients.persistence.PatientRepository;
import es.crisbr.dentasoft.tenancy.TenantContext;
import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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
 */
@Service
public class PatientExports {

    /** The version of the document's format: an incompatible change raises it. */
    public static final int FORMAT_VERSION = 1;

    /** The administrator, who reaches deactivated patients, with a clinical role, who may see health data. */
    private static final String EXPORTERS = "hasRole('ADMIN_CLINICA') and hasAnyRole('ODONTOLOGO', 'HIGIENISTA')";

    private final PatientRepository patients;
    private final List<PatientDataExportSection> sections;

    PatientExports(PatientRepository patients, List<PatientDataExportSection> sections) {
        Set<String> names = new HashSet<>(PatientExportDocument.HEADER);
        for (PatientDataExportSection section : sections) {
            if (!names.add(section.name())) {
                throw new IllegalStateException("Two fields of the patient export are called " + section.name());
            }
        }
        this.patients = patients;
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
