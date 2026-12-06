package es.crisbr.dentasoft.identity.persistence;

import es.crisbr.dentasoft.identity.ClinicRole;
import es.crisbr.dentasoft.identity.IdentityTestDatabase;
import es.crisbr.dentasoft.tenancy.TenantIsolationTest;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * A clinic never reads nor changes another clinic's memberships (V007, M02-T03). Each clinic's membership belongs to
 * its own invented user, whose account is created with the membership and kept until the class ends: the template
 * deletes the memberships after each test.
 */
class ClinicMembershipIsolationTests extends TenantIsolationTest<ClinicMembership> {

    private static final List<UUID> USERS = List.of(
            UUID.fromString("5f0c2b1e-0000-4000-8000-0000000001a1"),
            UUID.fromString("5f0c2b1e-0000-4000-8000-0000000001b2"));

    @Autowired
    private ClinicMembershipRepository memberships;

    @AfterAll
    static void deleteUsers() throws SQLException {
        IdentityTestDatabase.deleteUsers(USERS);
    }

    @Override
    protected JpaRepository<ClinicMembership, UUID> repository() {
        return memberships;
    }

    @Override
    protected String table() {
        return "clinic_membership";
    }

    /**
     * Its user's account first. Not in a {@code @BeforeAll}, which may run before the first test's context has migrated
     * the database (#209).
     */
    @Override
    protected ClinicMembership newEntity(int n) {
        try {
            IdentityTestDatabase.insertUser(USERS.get(n));
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return new ClinicMembership(USERS.get(n), Set.of(ClinicRole.ODONTOLOGO));
    }

    @Override
    protected void modify(ClinicMembership membership) {
        membership.setRoles(Set.of(ClinicRole.ADMIN_CLINICA, ClinicRole.ODONTOLOGO));
    }
}
