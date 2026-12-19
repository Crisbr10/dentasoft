package app.dentasoft.patients;

import java.util.Set;
import java.util.UUID;

/**
 * One section of a patient's data export, for the right of access (M04-T05, ADR 0029,
 * {@code docs/operaciones/exportacion-datos-paciente.md}). Every module that stores data of a patient contributes its
 * own as a Spring bean, so the patients module never depends on it; {@code PatientExportCoverageTests} fails if a table
 * with a patient's data is not covered by any section.
 *
 * <p>The export calls {@link #content} inside its own read-only transaction, with the active clinic set and once the
 * patient is known to exist in it, deactivated or not. A section:
 *
 * <ul>
 *   <li>reads through its repositories, never through an audited method ({@code @AuditedRead}): the export is audited
 *       as a whole, with a single {@code PATIENT_EXPORT} entry;
 *   <li>stores, sends and caches nothing;
 *   <li>returns records that Jackson serializes, whose {@code toString()} prints no personal or clinical value.
 * </ul>
 *
 * <p>Adding or renaming a field is a change of the export format: see the format's version policy.
 */
public interface PatientDataExportSection {

    /** The section's key in the document, in camelCase and unique among the sections. */
    String name();

    /**
     * The tables whose rows of the patient this section exports in full: every table with a {@code patient_id}, and
     * every table that references one of them, must be covered by some section.
     */
    Set<String> tables();

    /** The patient's data of this section, ready to be serialized as JSON. */
    Object content(UUID patientId);

    /**
     * The patient's data of this section when the patient is <em>blocked</em> (M04-T08, ADR 0039): the legal export
     * calls it instead of {@link #content}, in the same kind of transaction, once it knows the patient is blocked in the
     * active clinic.
     *
     * <p>A blocked patient is hidden from every read of the application: the entities of the patient and of what hangs
     * from them in other modules carry a restriction, so {@link #content} finds nothing for them, and that must stay
     * so. A section whose entities have that restriction overrides this method with reads that do not apply it,
     * dedicated to this one use (native queries); every other section's rows are not hidden, and this default is right
     * for it. A section never lifts the restriction for anything else.
     *
     * <p>It must return what {@link #content} returned before the patient was blocked, in the same format:
     * {@code PatientLegalExportApiTests} compares both, section by section.
     */
    default Object contentOfBlocked(UUID patientId) {
        return content(patientId);
    }
}
