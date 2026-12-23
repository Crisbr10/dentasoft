package app.dentasoft.patients.internal;

import app.dentasoft.patients.PatientNames;
import app.dentasoft.patients.persistence.PatientRepository;
import app.dentasoft.patients.persistence.PatientRepository.NameRow;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link PatientNames} over the patients of the active clinic. */
@Service
class PatientNamesService implements PatientNames {

    private final PatientRepository patients;

    PatientNamesService(PatientRepository patients) {
        this.patients = patients;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, PatientName> of(Collection<UUID> patientIds) {
        if (patientIds.isEmpty()) {
            return Map.of();
        }
        boolean seesDeactivated = Patients.isClinicAdmin();
        return patients.findNames(Set.copyOf(patientIds)).stream()
                .collect(Collectors.toMap(NameRow::id, row -> name(row, seesDeactivated)));
    }

    private static PatientName name(NameRow row, boolean seesDeactivated) {
        boolean deactivated = row.deletedAt() != null;
        return deactivated && !seesDeactivated
                ? PatientName.HIDDEN
                : new PatientName(row.givenName(), row.familyName(), deactivated);
    }
}
