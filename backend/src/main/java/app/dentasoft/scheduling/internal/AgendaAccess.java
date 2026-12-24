package app.dentasoft.scheduling.internal;

import app.dentasoft.identity.ActivePractitioners;
import app.dentasoft.scheduling.BlockScope;
import app.dentasoft.scheduling.persistence.AvailabilityBlockRepository;
import app.dentasoft.scheduling.persistence.PractitionerScheduleRepository;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Whether a practitioner manages a schedule or a block as their own (M06-T03): it is of their own active practitioner
 * record, found by their user ({@link ActivePractitioners#ownId()}). For the {@code @PreAuthorize} expressions of
 * {@link PractitionerSchedules} and {@link AgendaBlocks}, as {@code @agendaAccess}. Something that does not exist is
 * nobody's, so asking for another clinic's ids or made-up ones is a 403, never a hint of what exists.
 */
@Component("agendaAccess")
class AgendaAccess {

    /** Who manages everyone's weekly schedules. */
    static final String ADMIN = "hasRole('ADMIN_CLINICA')";

    /** Who manages every block, of a practitioner, a room or the clinic (M06-T07). */
    static final String ALL_BLOCKS = "hasAnyRole('ADMIN_CLINICA', 'RECEPCION')";

    /** Who may manage their own. */
    static final String CLINICAL = "hasAnyRole('ODONTOLOGO', 'HIGIENISTA')";

    private final ActivePractitioners practitioners;
    private final PractitionerScheduleRepository schedules;
    private final AvailabilityBlockRepository blocks;

    AgendaAccess(
            ActivePractitioners practitioners,
            PractitionerScheduleRepository schedules,
            AvailabilityBlockRepository blocks) {
        this.practitioners = practitioners;
        this.schedules = schedules;
        this.blocks = blocks;
    }

    @Transactional(readOnly = true)
    public boolean isOwn(@Nullable UUID practitionerRoleId) {
        return practitionerRoleId != null
                && practitioners.ownId().map(practitionerRoleId::equals).orElse(false);
    }

    @Transactional(readOnly = true)
    public boolean ownsSchedule(UUID scheduleId) {
        return schedules
                .findById(scheduleId)
                .map(schedule -> isOwn(schedule.getPractitionerRoleId()))
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public boolean ownsBlock(UUID blockId) {
        return blocks.findById(blockId)
                .filter(block -> block.getScope() == BlockScope.PRACTITIONER)
                .map(block -> isOwn(block.getPractitionerRoleId()))
                .orElse(false);
    }

    /** A new block of their own: only of {@link BlockScope#PRACTITIONER}, for themselves. */
    public boolean mayCreate(BlockScope scope, @Nullable UUID practitionerRoleId) {
        return scope == BlockScope.PRACTITIONER && isOwn(practitionerRoleId);
    }
}
