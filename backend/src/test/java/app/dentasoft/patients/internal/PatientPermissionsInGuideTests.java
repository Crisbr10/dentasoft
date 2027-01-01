package app.dentasoft.patients.internal;

import static app.dentasoft.GuidePermissions.Kind.DO;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import app.dentasoft.GuidePermissions;
import app.dentasoft.patients.PatientAppointments;
import app.dentasoft.patients.PatientNames.PatientName;
import app.dentasoft.patients.PatientStatusAction;
import app.dentasoft.patients.persistence.NationalIds;
import app.dentasoft.patients.persistence.Patient;
import app.dentasoft.patients.persistence.PatientRecordNumbers;
import app.dentasoft.patients.persistence.PatientRepository;
import app.dentasoft.patients.persistence.PatientRepository.NameRow;
import app.dentasoft.patients.persistence.PatientStatusChange;
import app.dentasoft.patients.persistence.PatientStatusChangeRepository;
import app.dentasoft.tenancy.ClinicDirectory;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * That only the administrator sees a deactivated patient is decided inside the methods, not in their
 * {@code @PreAuthorize}: it is compared here with «Permisos de cada rol», of the user guide.
 */
class PatientPermissionsInGuideTests {

    private static final String ROW = "Ver los pacientes de baja y reactivarlos";
    private static final UUID PATIENT = UUID.randomUUID();

    private final PatientRepository patients = mock(PatientRepository.class);
    private final PatientStatusChangeRepository changes = mock(PatientStatusChangeRepository.class);
    private final Patients service = new Patients(
            patients,
            changes,
            mock(PatientRecordNumbers.class),
            mock(NationalIds.class),
            mock(PatientAppointments.class),
            mock(ClinicDirectory.class));

    @Test
    void opensTheirRecord() {
        Patient deactivated = mock(Patient.class);
        when(deactivated.isDeleted()).thenReturn(true);
        when(deactivated.getVersion()).thenReturn(1L);
        when(patients.findById(any())).thenReturn(Optional.of(deactivated));
        PatientStatusChange change = mock(PatientStatusChange.class);
        when(change.getAction()).thenReturn(PatientStatusAction.DEACTIVATED);
        when(change.getReason()).thenReturn("DUPLICATE");
        when(changes.findFirstByPatientIdOrderByPatientVersionDesc(any())).thenReturn(Optional.of(change));

        GuidePermissions.assertSaysTheSame(
                ROW,
                DO,
                "«Patients.get» de un paciente de baja",
                (roles, own) -> GuidePermissions.as(roles, () -> {
                    try {
                        service.get(PATIENT);
                        return true;
                    } catch (PatientNotFoundException refused) {
                        return false;
                    }
                }));
    }

    @Test
    void readsTheirNameInTheAgenda() {
        when(patients.findNames(any()))
                .thenReturn(List.of(new NameRow(PATIENT, "Lucía", "Inventada Prueba", Instant.EPOCH)));
        PatientNamesService names = new PatientNamesService(patients);

        GuidePermissions.assertSaysTheSame(
                ROW,
                DO,
                "«PatientNames.of» de un paciente de baja",
                (roles, own) -> GuidePermissions.as(
                        roles, () -> names.of(List.of(PATIENT)).get(PATIENT) != PatientName.HIDDEN));
    }
}
