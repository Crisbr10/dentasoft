package app.dentasoft.scheduling.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import app.dentasoft.patients.PatientNames;
import app.dentasoft.patients.PatientNames.PatientName;
import app.dentasoft.scheduling.AppointmentSummary;
import app.dentasoft.scheduling.AppointmentSummary.AppointmentPatient;
import app.dentasoft.scheduling.persistence.Appointment;
import app.dentasoft.scheduling.persistence.AppointmentRepository;
import app.dentasoft.scheduling.persistence.AppointmentStatusChangeRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

/** The names of the patients in a page of appointments (M06-T05): read once for the whole page. */
class AppointmentNamesTests {

    private static final AppointmentFilter ALL = new AppointmentFilter(null, null, null, null, null, null, null);

    private final AppointmentRepository appointments = mock(AppointmentRepository.class);
    private final PatientNames names = mock(PatientNames.class);
    private final Appointments service = new Appointments(
            appointments, mock(AppointmentStatusChangeRepository.class), mock(AppointmentWriter.class), names);

    @Test
    void aPageReadsTheNamesOnceAndHidesTheOnesItDoesNotFind() {
        UUID known = UUID.randomUUID();
        UUID blockedMeanwhile = UUID.randomUUID();
        List<Appointment> page = List.of(of(known), of(blockedMeanwhile), of(known));
        when(appointments.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(page));
        when(names.of(anyCollection())).thenReturn(Map.of(known, new PatientName("Paciente", "Prueba", false)));

        Page<AppointmentSummary> list = service.list(ALL, PageRequest.of(0, 20));

        AppointmentPatient named = new AppointmentPatient("Paciente", "Prueba", false);
        assertThat(list.getContent())
                .extracting(AppointmentSummary::patient)
                .containsExactly(named, new AppointmentPatient(null, null, true), named);
        verify(names, times(1)).of(anyCollection());
    }

    /** Names are personal data: an object that ends up in a log does not print them. */
    @Test
    void noObjectPrintsAName() {
        assertThat(new PatientName("Paciente", "Prueba", false).toString()).doesNotContain("Paciente", "Prueba");
        assertThat(new AppointmentPatient("Paciente", "Prueba", false).toString())
                .doesNotContain("Paciente", "Prueba");
    }

    private static Appointment of(UUID patient) {
        Appointment appointment = mock(Appointment.class);
        when(appointment.getPatientId()).thenReturn(patient);
        return appointment;
    }
}
