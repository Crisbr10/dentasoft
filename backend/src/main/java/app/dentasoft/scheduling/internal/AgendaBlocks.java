package app.dentasoft.scheduling.internal;

import app.dentasoft.identity.ActivePractitioners;
import app.dentasoft.scheduling.AgendaBlock;
import app.dentasoft.scheduling.AgendaBlockResult;
import app.dentasoft.scheduling.BlockReason;
import app.dentasoft.scheduling.BlockScope;
import app.dentasoft.scheduling.BlockedAppointment;
import app.dentasoft.scheduling.persistence.Appointment;
import app.dentasoft.scheduling.persistence.AppointmentRepository;
import app.dentasoft.scheduling.persistence.AvailabilityBlock;
import app.dentasoft.scheduling.persistence.AvailabilityBlockRepository;
import app.dentasoft.shared.CurrentUser;
import app.dentasoft.tenancy.ActiveLocations;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Blocks of a practitioner, a room or the whole clinic: holidays, vacations, training (M06-T03, ADR 0040). Whoever
 * works with the agenda reads them; {@code ADMIN_CLINICA} and {@code RECEPCION} manage all of them (M06-T07), and a
 * dentist or hygienist the blocks of their own practitioner record ({@link AgendaAccess}).
 *
 * <p>A block cancels no appointment: creating or changing one returns the appointments it overlaps, identifiers and
 * times only, so reception decides what to do with each. Nor does it stop new ones: giving an appointment checks
 * neither schedules nor blocks, and the agenda screen warns (M06-T05).
 */
@Service
@PreAuthorize(PractitionerSchedules.AGENDA)
public class AgendaBlocks {

    /** The longest block, as the database allows (V031), and the longest period a list covers. */
    static final Duration MAX_PERIOD = Duration.ofDays(366);

    private final AvailabilityBlockRepository blocks;
    private final AppointmentRepository appointments;
    private final ActivePractitioners practitioners;
    private final ActiveLocations locations;

    AgendaBlocks(
            AvailabilityBlockRepository blocks,
            AppointmentRepository appointments,
            ActivePractitioners practitioners,
            ActiveLocations locations) {
        this.blocks = blocks;
        this.appointments = appointments;
        this.practitioners = practitioners;
        this.locations = locations;
    }

    /**
     * The blocks that overlap the period, whose end is not included, by start.
     *
     * @throws AvailabilityException if the period does not end after it starts or is longer than 366 days
     */
    @Transactional(readOnly = true)
    public List<AgendaBlock> list(Instant from, Instant to) {
        if (!from.isBefore(to) || Duration.between(from, to).compareTo(MAX_PERIOD) > 0) {
            throw new AvailabilityException(AvailabilityProblem.INVALID_PERIOD);
        }
        return blocks.findAllOverlapping(from, to).stream()
                .map(AgendaBlocks::block)
                .toList();
    }

    /**
     * @throws AvailabilityException if its references do not match its scope, or its interval is not valid
     * @throws app.dentasoft.identity.PractitionerUnavailableException if its practitioner is not active in the clinic
     * @throws app.dentasoft.tenancy.LocationUnavailableException if its room is not active in the clinic
     */
    @PreAuthorize(AgendaAccess.ALL_BLOCKS + " or (" + AgendaAccess.CLINICAL
            + " and @agendaAccess.mayCreate(#request.scope(), #request.practitionerRoleId()))")
    @Transactional
    public AgendaBlockResult create(NewBlock request) {
        requireInterval(request.startsAt(), request.endsAt());
        AvailabilityBlock block = switch (request.scope()) {
            case PRACTITIONER -> {
                UUID practitioner = requireOnly(request.practitionerRoleId(), request.locationId());
                practitioners.requireActive(practitioner);
                yield AvailabilityBlock.ofPractitioner(
                        practitioner, request.reason(), request.startsAt(), request.endsAt());
            }
            case ROOM -> {
                UUID room = requireOnly(request.locationId(), request.practitionerRoleId());
                locations.requireActive(room);
                yield AvailabilityBlock.ofRoom(room, request.reason(), request.startsAt(), request.endsAt());
            }
            case CLINIC -> {
                if (request.practitionerRoleId() != null || request.locationId() != null) {
                    throw new AvailabilityException(AvailabilityProblem.INVALID_BLOCK_SCOPE);
                }
                yield AvailabilityBlock.ofClinic(request.reason(), request.startsAt(), request.endsAt());
            }
        };
        return result(save(block));
    }

    /**
     * Changes its reason or its interval; its scope, practitioner and room never change.
     *
     * @throws AvailabilityException if it does not exist, changed since {@code version} or its interval is not valid
     */
    @PreAuthorize(AgendaAccess.ALL_BLOCKS + " or (" + AgendaAccess.CLINICAL + " and @agendaAccess.ownsBlock(#id))")
    @Transactional
    public AgendaBlockResult change(UUID id, BlockReason reason, Instant startsAt, Instant endsAt, long version) {
        requireInterval(startsAt, endsAt);
        AvailabilityBlock block = find(id, version);
        block.change(reason, startsAt, endsAt);
        return result(save(block));
    }

    /**
     * Gives its time back to the agenda. The row stays (V031), so the audit log can point to it.
     *
     * @throws AvailabilityException if it does not exist or changed since {@code version}
     */
    @PreAuthorize(AgendaAccess.ALL_BLOCKS + " or (" + AgendaAccess.CLINICAL + " and @agendaAccess.ownsBlock(#id))")
    @Transactional
    public void remove(UUID id, long version) {
        AvailabilityBlock block = find(id, version);
        block.remove(CurrentUser.id().orElseThrow(), Instant.now().truncatedTo(ChronoUnit.MICROS));
        save(block);
    }

    private AvailabilityBlock find(UUID id, long version) {
        AvailabilityBlock block =
                blocks.findById(id).orElseThrow(() -> new AvailabilityException(AvailabilityProblem.BLOCK_NOT_FOUND));
        if (block.getVersion() == null || block.getVersion() != version) {
            throw new AvailabilityException(AvailabilityProblem.VERSION_CONFLICT);
        }
        return block;
    }

    private AvailabilityBlock save(AvailabilityBlock block) {
        try {
            return blocks.saveAndFlush(block);
        } catch (OptimisticLockingFailureException concurrentChange) {
            throw new AvailabilityException(AvailabilityProblem.VERSION_CONFLICT);
        }
    }

    /** The appointments the block overlaps that keep their slot: those of its practitioner, room or whole clinic. */
    private AgendaBlockResult result(AvailabilityBlock block) {
        Instant from = block.getStartsAt();
        Instant to = block.getEndsAt();
        List<Appointment> affected = switch (block.getScope()) {
            case PRACTITIONER ->
                appointments.findAllKeepingSlotWithPractitioner(
                        Objects.requireNonNull(block.getPractitionerRoleId()), from, to);
            case ROOM -> appointments.findAllKeepingSlotInRoom(Objects.requireNonNull(block.getLocationId()), from, to);
            case CLINIC -> appointments.findAllKeepingSlotBetween(from, to);
        };
        return new AgendaBlockResult(
                block(block),
                affected.stream()
                        .map(appointment -> new BlockedAppointment(
                                appointment.getId(),
                                appointment.getPractitionerRoleId(),
                                appointment.getLocationId(),
                                appointment.getStartsAt(),
                                appointment.getEndsAt()))
                        .toList());
    }

    private static void requireInterval(Instant startsAt, Instant endsAt) {
        if (!startsAt.isBefore(endsAt) || Duration.between(startsAt, endsAt).compareTo(MAX_PERIOD) > 0) {
            throw new AvailabilityException(AvailabilityProblem.INVALID_BLOCK_INTERVAL);
        }
    }

    /** {@code required}, when {@code forbidden} is missing: the references its scope needs, and nothing else. */
    private static UUID requireOnly(@Nullable UUID required, @Nullable UUID forbidden) {
        if (required == null || forbidden != null) {
            throw new AvailabilityException(AvailabilityProblem.INVALID_BLOCK_SCOPE);
        }
        return required;
    }

    private static AgendaBlock block(AvailabilityBlock block) {
        return new AgendaBlock(
                block.getId(),
                block.getScope(),
                block.getPractitionerRoleId(),
                block.getLocationId(),
                block.getReason(),
                block.getStartsAt(),
                block.getEndsAt(),
                block.getVersion());
    }

    /**
     * A new block; already checked for presence by the web layer.
     *
     * @param practitionerRoleId only, and required, for {@link BlockScope#PRACTITIONER}
     * @param locationId only, and required, for {@link BlockScope#ROOM}
     * @param endsAt not included
     */
    public record NewBlock(
            BlockScope scope,
            @Nullable UUID practitionerRoleId,
            @Nullable UUID locationId,
            BlockReason reason,
            Instant startsAt,
            Instant endsAt) {}
}
