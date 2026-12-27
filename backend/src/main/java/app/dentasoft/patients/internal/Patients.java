package app.dentasoft.patients.internal;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedEntityId;
import app.dentasoft.audit.AuditedListRead;
import app.dentasoft.audit.AuditedRead;
import app.dentasoft.patients.AdministrativeSex;
import app.dentasoft.patients.PatientAppointments;
import app.dentasoft.patients.PatientAppointments.PendingAppointment;
import app.dentasoft.patients.PatientAppointments.PendingAppointments;
import app.dentasoft.patients.PatientDeactivationReason;
import app.dentasoft.patients.PatientReactivationReason;
import app.dentasoft.patients.PatientStatusAction;
import app.dentasoft.patients.PatientStatusFilter;
import app.dentasoft.patients.internal.PatientAppointmentsException.Problem;
import app.dentasoft.patients.persistence.NationalIds;
import app.dentasoft.patients.persistence.Patient;
import app.dentasoft.patients.persistence.PatientRecordNumbers;
import app.dentasoft.patients.persistence.PatientRepository;
import app.dentasoft.patients.persistence.PatientSearchTerms;
import app.dentasoft.patients.persistence.PatientStatusChange;
import app.dentasoft.patients.persistence.PatientStatusChangeRepository;
import app.dentasoft.shared.PageLimits;
import app.dentasoft.tenancy.ClinicDirectory;
import app.dentasoft.tenancy.TenantContext;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The active clinic's patients (M04-T02): admission, changes, reading and search.
 *
 * <p>Who sees what is decided here, with a different type for each view, never by hiding fields in the client:
 *
 * <ul>
 *   <li>{@link PatientDetails} and {@link PatientSummary}, the administrative data, for every member of the clinic;
 *   <li>the medical history and the allergies, only for {@code ODONTOLOGO} and {@code HIGIENISTA}, in {@link
 *       ClinicalRecords}.
 * </ul>
 *
 * <p>A patient's record number comes from the clinic's counter ({@link PatientRecordNumbers}) in the admission's
 * transaction: concurrent admissions get different numbers, and a failed one leaves no gap.
 *
 * <p>Possible duplicates ({@link #duplicates}) are a warning the client shows before saving: an admission is never
 * refused because of one. They are searched in the active clinic only, like everything else here. The only exception
 * is the document of a deactivated patient: that patient is reactivated instead of admitted again.
 *
 * <p>A patient is never deleted, only deactivated (M04-T05, ADR 0029), with a reason from a closed list stored in
 * {@link PatientStatusChange}. Only {@code ADMIN_CLINICA} sees deactivated patients: searches leave them out unless the
 * administrator asks for them, and for every other role they do not exist, a 404 like another clinic's patient. A
 * deactivated patient is read-only: nobody changes them until an administrator reactivates them.
 */
@Service
public class Patients {

    /** Any member of the active clinic: the roles exist only there (ADR 0015). */
    private static final String MEMBER =
            "hasAnyRole('ADMIN_CLINICA', 'ODONTOLOGO', 'HIGIENISTA', 'RECEPCION', 'FACTURACION')";

    /** Who admits patients and changes their administrative data. */
    private static final String EDITOR = "hasAnyRole('ADMIN_CLINICA', 'ODONTOLOGO', 'HIGIENISTA', 'RECEPCION')";

    /** Who deactivates a patient. */
    private static final String DEACTIVATORS = "hasAnyRole('ADMIN_CLINICA', 'RECEPCION')";

    /** Who reactivates a patient: the only role that sees deactivated patients. */
    private static final String ADMIN = "hasRole('ADMIN_CLINICA')";

    /** Any member searches the patients in use; only {@code ADMIN_CLINICA} asks for deactivated ones. */
    private static final String SEARCHERS = MEMBER
            + " and (#search.status() == T(app.dentasoft.patients.PatientStatusFilter).ACTIVE"
            + " or hasRole('ADMIN_CLINICA'))";

    /** The authority of {@code ADMIN_CLINICA} in the active clinic (ADR 0015). */
    private static final String ADMIN_AUTHORITY = "ROLE_ADMIN_CLINICA";

    private static final ZoneId DEFAULT_ZONE = ZoneId.of("Europe/Madrid");

    /** The most words a search by name takes. */
    static final int MAX_NAME_WORDS = 6;

    private final PatientRepository patients;
    private final PatientStatusChangeRepository statusChanges;
    private final PatientRecordNumbers recordNumbers;
    private final NationalIds nationalIds;
    private final PatientAppointments appointments;
    private final ClinicDirectory clinics;

    Patients(
            PatientRepository patients,
            PatientStatusChangeRepository statusChanges,
            PatientRecordNumbers recordNumbers,
            NationalIds nationalIds,
            PatientAppointments appointments,
            ClinicDirectory clinics) {
        this.patients = patients;
        this.statusChanges = statusChanges;
        this.recordNumbers = recordNumbers;
        this.nationalIds = nationalIds;
        this.appointments = appointments;
        this.clinics = clinics;
    }

    /**
     * Admits a patient with the clinic's next record number.
     *
     * @throws DeactivatedPatientExistsException if a deactivated patient of the clinic has the same document
     */
    @PreAuthorize(EDITOR)
    @Transactional
    public PatientDetails create(PatientData data) {
        String nationalId = data.nationalId();
        if (nationalId != null
                && patients.existsByNationalIdHashAndDeletedAtIsNotNull(nationalIds.hashOf(nationalId))) {
            throw new DeactivatedPatientExistsException();
        }
        Patient patient = new Patient(recordNumbers.next(), data.givenName(), data.familyName());
        apply(patient, data);
        patients.saveAndFlush(patient);
        return PatientDetails.of(patient, null);
    }

    /**
     * Replaces the patient's administrative data. A new document gets its new blind index: the patient is then found
     * by it, and no longer by the old one.
     *
     * @throws PatientNotFoundException if the active clinic has no patient in use with {@code id}
     * @throws PatientVersionConflictException if the patient changed since the client read {@code version}
     */
    @PreAuthorize(EDITOR)
    @Transactional
    public PatientDetails update(UUID id, PatientData data, long version) {
        Patient patient = findInUse(id);
        Long current = patient.getVersion();
        if (current == null || current != version) {
            throw new PatientVersionConflictException();
        }
        patient.setGivenName(data.givenName());
        patient.setFamilyName(data.familyName());
        apply(patient, data);
        flush();
        return PatientDetails.of(patient, null);
    }

    /**
     * The appointments that the patient's deactivation has to deal with, to warn of them before it (ADR 0043). A
     * deactivated patient is found by {@code ADMIN_CLINICA} only. Audited as a read of the clinic's appointments.
     *
     * @throws PatientNotFoundException if the active clinic has no patient with {@code id} that the user may see
     */
    @AuditedListRead(AuditEntityType.APPOINTMENT)
    @PreAuthorize(DEACTIVATORS)
    @Transactional(readOnly = true)
    public PatientPendingAppointments pendingAppointments(UUID id) {
        if (find(id).isDeleted() && !isClinicAdmin()) {
            throw new PatientNotFoundException();
        }
        PendingAppointments pending = appointments.pendingOf(id);
        ZoneId zone = clinics.timeZone(TenantContext.current()).orElse(DEFAULT_ZONE);
        return new PatientPendingAppointments(zone.getId(), pending.upcoming(), pending.underWay(), pending.unclosed());
    }

    /**
     * Deactivates the patient and cancels their appointments to come, all in one transaction (ADR 0043). Nothing is
     * deleted, and the change is stored with its reason. Their contacts, clinical data and consents stay exactly as
     * they were (ADR 0029), and so do their other appointments.
     *
     * <p>The locks, always in this order: the agenda, the patient and the appointments. Giving or moving an appointment
     * takes them in the same one.
     *
     * @param seen the appointments to come that the user was warned of: exactly the ones there are, or nothing changes
     * @throws PatientAppointmentsException if one is under way, or they are not the ones in {@code seen}
     * @throws PatientNotFoundException if the active clinic has no patient in use with {@code id}, or the user, not
     *     being {@code ADMIN_CLINICA}, asks for a deactivated one
     * @throws PatientStatusConflictException if an administrator deactivates a deactivated patient
     */
    @PreAuthorize(DEACTIVATORS)
    @Transactional
    public void deactivate(UUID id, PatientDeactivationReason reason, Set<SeenAppointment> seen) {
        appointments.lockAgendaOf(id);
        patients.lockToTakeOutOfUse(id);
        Patient patient = lock(id);
        if (patient.isDeleted()) {
            if (!isClinicAdmin()) {
                // For anyone else, a deactivated patient does not exist: a 409 would tell them otherwise.
                throw new PatientNotFoundException();
            }
            throw new PatientStatusConflictException(true);
        }
        // Read again: while this waited for the locks, the agenda may have changed.
        PendingAppointments pending = appointments.pendingOf(id);
        if (!pending.underWay().isEmpty()) {
            throw new PatientAppointmentsException(Problem.UNDER_WAY);
        }
        Set<SeenAppointment> found = pending.upcoming().stream()
                .map(appointment -> new SeenAppointment(appointment.id(), appointment.version()))
                .collect(Collectors.toSet());
        if (!found.equals(seen) || !appointments.cancel(pending.upcoming())) {
            throw new PatientAppointmentsException(Problem.CHANGED);
        }
        patient.deactivate(Instant.now());
        statusChanges.save(PatientStatusChange.deactivation(patient.getId(), reason, nextVersion(patient)));
        flush();
    }

    /**
     * Puts a deactivated patient back in use, exactly as they were, and stores the change with its reason. The
     * appointments that the deactivation cancelled stay cancelled: their slots may be taken.
     *
     * @throws PatientNotFoundException if the active clinic has no patient with {@code id}
     * @throws PatientStatusConflictException if the patient is in use
     */
    @PreAuthorize(ADMIN)
    @Transactional
    public PatientDetails reactivate(UUID id, PatientReactivationReason reason) {
        Patient patient = lock(id);
        if (!patient.isDeleted()) {
            throw new PatientStatusConflictException(false);
        }
        patient.reactivate();
        statusChanges.save(PatientStatusChange.reactivation(patient.getId(), reason, nextVersion(patient)));
        flush();
        return PatientDetails.of(patient, null);
    }

    /**
     * The administrative data of the patient. A deactivated patient is found by {@code ADMIN_CLINICA} only, with when
     * and why they were deactivated.
     *
     * @throws PatientNotFoundException if the active clinic has no patient with {@code id} that the user may see
     */
    @AuditedRead(AuditEntityType.PATIENT)
    @PreAuthorize(MEMBER)
    @Transactional(readOnly = true)
    public PatientDetails get(@AuditedEntityId UUID id) {
        Patient patient = find(id);
        if (!patient.isDeleted()) {
            return PatientDetails.of(patient, null);
        }
        if (!isClinicAdmin()) {
            throw new PatientNotFoundException();
        }
        return PatientDetails.of(patient, deactivationReason(patient));
    }

    /**
     * One page of the clinic's patients that match every criterion given; all of them if none is. Only the patients in
     * use, unless an {@code ADMIN_CLINICA} asks for the deactivated ones ({@link PatientSearch#status()}).
     */
    @AuditedListRead(AuditEntityType.PATIENT)
    @PreAuthorize(SEARCHERS)
    @Transactional(readOnly = true)
    public Page<PatientSummary> search(PatientSearch search, Pageable pageable) {
        Pageable requested = PageLimits.bounded(pageable, PatientRepository.SORTABLE);
        // The id last: names repeat, and rows that tie have no fixed order, so pages could overlap.
        Pageable bounded = PageRequest.of(
                requested.getPageNumber(),
                requested.getPageSize(),
                requested.getSort().and(Sort.by("id")));
        return patients.findAll(specification(search), bounded).map(PatientSummary::of);
    }

    /**
     * The clinic's patients in use that may be the same person as a new one: the same document, or the same names and
     * date of birth. At most ten of each.
     */
    @AuditedListRead(AuditEntityType.PATIENT)
    @PreAuthorize(EDITOR)
    @Transactional(readOnly = true)
    public List<PatientDuplicate> duplicates(DuplicateQuery query) {
        Map<UUID, DuplicateMatch> found = new LinkedHashMap<>();
        String nationalId = query.nationalId();
        if (nationalId != null) {
            String hash = nationalIds.hashOf(nationalId);
            for (Patient patient : patients.findTop10ByNationalIdHashAndDeletedAtIsNullOrderByRecordNumber(hash)) {
                found.computeIfAbsent(patient.getId(), key -> new DuplicateMatch(patient))
                        .reasons
                        .add(DuplicateReason.NATIONAL_ID);
            }
        }
        LocalDate birthDate = query.birthDate();
        if (birthDate != null) {
            String name = PatientSearchTerms.name(query.givenName(), query.familyName());
            for (Patient patient :
                    patients.findTop10ByNameSearchAndBirthDateAndDeletedAtIsNullOrderByRecordNumber(name, birthDate)) {
                found.computeIfAbsent(patient.getId(), key -> new DuplicateMatch(patient))
                        .reasons
                        .add(DuplicateReason.NAME_AND_BIRTH_DATE);
            }
        }
        return found.values().stream().map(DuplicateMatch::details).toList();
    }

    private Specification<Patient> specification(PatientSearch search) {
        Specification<Patient> specification = switch (search.status()) {
            case ACTIVE -> (root, query, builder) -> builder.isNull(root.get("deletedAt"));
            case DEACTIVATED -> (root, query, builder) -> builder.isNotNull(root.get("deletedAt"));
            case ALL -> (root, query, builder) -> builder.conjunction();
        };
        String name = search.name();
        if (name != null) {
            for (String word : PatientSearchTerms.wordsOf(name).stream()
                    .limit(MAX_NAME_WORDS)
                    .toList()) {
                // Escaped: a % or _ typed by the user is looked for as such, never as a wildcard.
                String pattern = "%" + PatientSearchTerms.escapeLike(word) + "%";
                specification = specification.and(
                        (root, query, builder) -> builder.like(root.get("nameSearch"), pattern, '\\'));
            }
        }
        String phone = PatientSearchTerms.phone(search.phone());
        if (phone != null) {
            specification = specification.and((root, query, builder) -> builder.equal(root.get("phoneSearch"), phone));
        }
        Long recordNumber = search.recordNumber();
        if (recordNumber != null) {
            specification =
                    specification.and((root, query, builder) -> builder.equal(root.get("recordNumber"), recordNumber));
        }
        String nationalId = search.nationalId();
        if (nationalId != null) {
            String hash = nationalIds.hashOf(nationalId);
            specification =
                    specification.and((root, query, builder) -> builder.equal(root.get("nationalIdHash"), hash));
        }
        return specification;
    }

    private void apply(Patient patient, PatientData data) {
        patient.setBirthDate(data.birthDate());
        patient.setSex(data.sex());
        String nationalId = data.nationalId();
        patient.setNationalId(nationalId == null ? null : nationalIds.of(nationalId));
        patient.setPhone(data.phone());
        patient.setEmail(data.email());
        patient.setAddressLine(data.addressLine());
        patient.setPostalCode(data.postalCode());
        patient.setCity(data.city());
        patient.setProvince(data.province());
        patient.setCountryCode(data.countryCode());
        patient.setPreferredLanguage(data.preferredLanguage());
    }

    /** Hibernate only finds the active clinic's patients: another clinic's id is not found either. */
    private Patient find(UUID id) {
        return patients.findById(id).orElseThrow(PatientNotFoundException::new);
    }

    /** The patient, if in use: a deactivated patient is read-only until reactivated. */
    private Patient findInUse(UUID id) {
        Patient patient = find(id);
        if (patient.isDeleted()) {
            throw new PatientNotFoundException();
        }
        return patient;
    }

    /**
     * The patient, locked until the transaction ends, as every change of their status or clinical data locks them
     * first ({@link PatientRepository#findByIdForUpdate}).
     */
    private Patient lock(UUID id) {
        return patients.findByIdForUpdate(id).orElseThrow(PatientNotFoundException::new);
    }

    /** The version the change being made leaves: Hibernate adds one to the patient's version when it flushes. */
    private static long nextVersion(Patient patient) {
        Long version = patient.getVersion();
        if (version == null) {
            throw new IllegalStateException("A stored patient always has a version");
        }
        return version + 1;
    }

    private void flush() {
        try {
            patients.flush();
        } catch (OptimisticLockingFailureException concurrentChange) {
            throw new PatientVersionConflictException();
        }
    }

    /** Why the deactivated patient was deactivated: their last change of status, which the database requires. */
    private PatientDeactivationReason deactivationReason(Patient patient) {
        return statusChanges
                .findFirstByPatientIdOrderByPatientVersionDesc(patient.getId())
                .filter(change -> change.getAction() == PatientStatusAction.DEACTIVATED)
                .map(change -> PatientDeactivationReason.valueOf(change.getReason()))
                .orElseThrow(() -> new IllegalStateException("A deactivated patient without their deactivation"));
    }

    /** Whether the user is {@code ADMIN_CLINICA} in the active clinic, whatever other roles they have. */
    static boolean isClinicAdmin() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null
                && authentication.getAuthorities().stream()
                        .map(GrantedAuthority::getAuthority)
                        .anyMatch(ADMIN_AUTHORITY::equals);
    }

    /** The administrative data of a patient, already validated and normalized by the API. */
    public record PatientData(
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
            @Nullable String preferredLanguage) {

        /** Never prints personal data, should the data end up in a log. */
        @Override
        public String toString() {
            return "PatientData[sex=" + sex + "]";
        }
    }

    /**
     * What to search patients by; {@code null} criteria are not used. Every criterion given must match.
     *
     * @param name words that must all appear in the patient's names, in any case and with or without accents
     * @param phone the telephone, in any of the forms {@link PatientSearchTerms#phone} normalizes
     * @param recordNumber the record number
     * @param nationalId the DNI or NIE, already normalized: an equality on its blind index
     * @param status which patients by their status; {@code null} is {@link PatientStatusFilter#ACTIVE}
     */
    public record PatientSearch(
            @Nullable String name,
            @Nullable String phone,
            @Nullable Long recordNumber,
            @Nullable String nationalId,
            PatientStatusFilter status) {

        public PatientSearch {
            if (status == null) {
                status = PatientStatusFilter.ACTIVE;
            }
        }

        /** Never prints the terms, which are personal data. */
        @Override
        public String toString() {
            return "PatientSearch[name=" + (name != null) + ", phone=" + (phone != null) + ", recordNumber="
                    + (recordNumber != null) + ", nationalId=" + (nationalId != null) + ", status=" + status + "]";
        }
    }

    /**
     * A patient about to be admitted, to look for possible duplicates of: by document, if it has one, and by names and
     * date of birth, if it has one.
     */
    public record DuplicateQuery(
            String givenName,
            String familyName,
            @Nullable LocalDate birthDate,
            @Nullable String nationalId) {

        /** Never prints personal data. */
        @Override
        public String toString() {
            return "DuplicateQuery[birthDate=" + (birthDate != null) + ", nationalId=" + (nationalId != null) + "]";
        }
    }

    /** Why a patient may be a duplicate. */
    public enum DuplicateReason {
        NATIONAL_ID,
        NAME_AND_BIRTH_DATE
    }

    /**
     * The administrative data of a patient: no medical history, no allergies. {@code deactivatedAt} and {@code
     * deactivationReason} are {@code null} while the patient is in use; only {@code ADMIN_CLINICA} gets a deactivated
     * patient.
     */
    public record PatientDetails(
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
            long version,
            @Nullable Instant deactivatedAt,
            @Nullable PatientDeactivationReason deactivationReason) {

        static PatientDetails of(Patient patient, @Nullable PatientDeactivationReason deactivationReason) {
            return new PatientDetails(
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
                    patient.getVersion(),
                    patient.getDeletedAt(),
                    deactivationReason);
        }

        /** Never prints personal data, should the details end up in a log. */
        @Override
        public String toString() {
            return "PatientDetails[id=" + id + ", version=" + version + "]";
        }
    }

    /**
     * A patient in a list of results: enough to recognise them, nothing clinical. {@code deactivatedAt} is {@code null}
     * for a patient in use; only {@code ADMIN_CLINICA} gets deactivated ones.
     */
    public record PatientSummary(
            UUID id,
            long recordNumber,
            String givenName,
            String familyName,
            @Nullable LocalDate birthDate,
            @Nullable String phone,
            @Nullable Instant deactivatedAt) {

        static PatientSummary of(Patient patient) {
            return new PatientSummary(
                    patient.getId(),
                    patient.getRecordNumber(),
                    patient.getGivenName(),
                    patient.getFamilyName(),
                    patient.getBirthDate(),
                    patient.getPhone(),
                    patient.getDeletedAt());
        }

        /** Never prints personal data. */
        @Override
        public String toString() {
            return "PatientSummary[id=" + id + "]";
        }
    }

    /** A possible duplicate of a new patient, from the active clinic, and why. */
    public record PatientDuplicate(
            UUID id,
            long recordNumber,
            String givenName,
            String familyName,
            @Nullable LocalDate birthDate,
            List<DuplicateReason> reasons) {

        /** Never prints personal data. */
        @Override
        public String toString() {
            return "PatientDuplicate[id=" + id + ", reasons=" + reasons + "]";
        }
    }

    /** A patient found as a possible duplicate, and the reasons found so far. */
    private static final class DuplicateMatch {

        private final Patient patient;
        private final Set<DuplicateReason> reasons = EnumSet.noneOf(DuplicateReason.class);

        DuplicateMatch(Patient patient) {
            this.patient = patient;
        }

        PatientDuplicate details() {
            return new PatientDuplicate(
                    patient.getId(),
                    patient.getRecordNumber(),
                    patient.getGivenName(),
                    patient.getFamilyName(),
                    patient.getBirthDate(),
                    // In the order of DuplicateReason: an EnumSet iterates by ordinal.
                    List.copyOf(reasons));
        }
    }

    /**
     * What a deactivation finds in the agenda, as {@link PatientAppointments.PendingAppointments}.
     *
     * @param timeZone the clinic's, in which the times are to be shown
     */
    public record PatientPendingAppointments(
            String timeZone,
            List<PendingAppointment> upcoming,
            List<PendingAppointment> underWay,
            List<PendingAppointment> unclosed) {}
}
