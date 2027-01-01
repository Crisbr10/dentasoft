package app.dentasoft.scheduling.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import app.dentasoft.identity.ActivePractitioners;
import app.dentasoft.scheduling.BlockReason;
import app.dentasoft.scheduling.persistence.AvailabilityBlock;
import app.dentasoft.scheduling.persistence.AvailabilityBlockRepository;
import app.dentasoft.scheduling.persistence.PractitionerSchedule;
import app.dentasoft.scheduling.persistence.PractitionerScheduleRepository;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Optional;
import java.util.UUID;

/**
 * The real {@code @agendaAccess} of the agenda's {@code @PreAuthorize}, for a user who is {@link #MINE}, in a clinic
 * where every stored schedule and block belongs to one practitioner.
 */
public final class AgendaAccessInGuide {

    public static final UUID MINE = UUID.randomUUID();
    public static final UUID SOMEONE_ELSE = UUID.randomUUID();

    private AgendaAccessInGuide() {}

    /** With the practitioner's own block of an hour or, if {@code wholeClinic}, a block of the clinic. */
    public static Object of(UUID owner, boolean wholeClinic) {
        ActivePractitioners practitioners = mock(ActivePractitioners.class);
        when(practitioners.ownId()).thenReturn(Optional.of(MINE));

        PractitionerScheduleRepository schedules = mock(PractitionerScheduleRepository.class);
        when(schedules.findById(any()))
                .thenReturn(Optional.of(new PractitionerSchedule(
                        owner,
                        DayOfWeek.MONDAY,
                        LocalTime.of(9, 0),
                        LocalTime.of(14, 0),
                        LocalDate.of(2030, 1, 7),
                        null)));

        Instant start = Instant.parse("2030-01-07T09:00:00Z");
        Instant end = Instant.parse("2030-01-07T10:00:00Z");
        AvailabilityBlockRepository blocks = mock(AvailabilityBlockRepository.class);
        when(blocks.findById(any()))
                .thenReturn(Optional.of(
                        wholeClinic
                                ? AvailabilityBlock.ofClinic(BlockReason.OTHER, start, end)
                                : AvailabilityBlock.ofPractitioner(owner, BlockReason.OTHER, start, end)));
        return new AgendaAccess(practitioners, schedules, blocks);
    }
}
