package app.dentasoft.scheduling.persistence;

import app.dentasoft.identity.PractitionerSpecialty;
import app.dentasoft.identity.persistence.PractitionerRole;
import app.dentasoft.identity.persistence.PractitionerRoleRepository;
import app.dentasoft.scheduling.BlockReason;
import app.dentasoft.tenancy.TenantIsolationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/** A clinic never reads nor changes another clinic's blocks (V031, M06-T03). */
class AvailabilityBlockIsolationTests extends TenantIsolationTest<AvailabilityBlock> {

    private static final Instant START = Instant.parse("2030-03-04T08:00:00Z");

    @Autowired
    private AvailabilityBlockRepository blocks;

    @Autowired
    private PractitionerRoleRepository practitioners;

    @Override
    protected JpaRepository<AvailabilityBlock, UUID> repository() {
        return blocks;
    }

    @Override
    protected String table() {
        return "availability_block";
    }

    /** Its practitioner first, in the same clinic and transaction. */
    @Override
    protected AvailabilityBlock newEntity(int n) {
        UUID practitioner = practitioners
                .save(new PractitionerRole(null, "Dra. Pruebas " + n, PractitionerSpecialty.DENTAL_HYGIENE, "#1E88E5"))
                .getId();
        return AvailabilityBlock.ofPractitioner(
                practitioner, BlockReason.VACATION, START, START.plus(Duration.ofDays(5)));
    }

    @Override
    protected void modify(AvailabilityBlock block) {
        block.change(BlockReason.TRAINING, block.getStartsAt(), block.getEndsAt());
    }

    @Override
    protected List<String> tablesToClean() {
        return List.of(table(), "practitioner_role");
    }
}
