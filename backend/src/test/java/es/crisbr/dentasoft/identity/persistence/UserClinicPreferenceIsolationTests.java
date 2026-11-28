package es.crisbr.dentasoft.identity.persistence;

import es.crisbr.dentasoft.TestData;
import es.crisbr.dentasoft.WithJwtUser;
import es.crisbr.dentasoft.identity.AgendaView;
import es.crisbr.dentasoft.identity.ClinicRole;
import es.crisbr.dentasoft.identity.IdentityTestDatabase;
import es.crisbr.dentasoft.tenancy.TenantIsolationTest;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * A clinic never reads nor changes another clinic's preferences (V015, M02-T10). Both rows belong to the same user,
 * signed in and a member of both clinics: the restrictive {@code own_preferences} policy lets that user's rows
 * through, so what keeps clinic B's row out is the clinic isolation alone. {@code UserPreferenceDatabaseTests} covers
 * the policy between users.
 */
@WithJwtUser(sub = UserClinicPreferenceIsolationTests.USER)
class UserClinicPreferenceIsolationTests extends TenantIsolationTest<UserClinicPreference> {

    static final String USER = "5f0c2b1e-0000-4000-8000-0000000011a1";

    @Autowired
    private UserClinicPreferenceRepository preferences;

    @AfterAll
    static void deleteUser() throws SQLException {
        IdentityTestDatabase.deleteUsers(List.of(UUID.fromString(USER)));
    }

    @Override
    protected JpaRepository<UserClinicPreference, UUID> repository() {
        return preferences;
    }

    @Override
    protected String table() {
        return "user_clinic_preference";
    }

    /**
     * Its account and membership first: a user only has preferences in a clinic they belong to. Not in a
     * {@code @BeforeAll}, which may run before the first test's context has migrated the database.
     */
    @Override
    protected UserClinicPreference newEntity(int n) {
        try {
            IdentityTestDatabase.insertUser(UUID.fromString(USER));
            IdentityTestDatabase.insertMembership(
                    n == 0 ? TestData.CLINIC_A.id() : TestData.CLINIC_B.id(),
                    UUID.fromString(USER),
                    ClinicRole.ODONTOLOGO,
                    true);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        UserClinicPreference preference = new UserClinicPreference(UUID.fromString(USER));
        preference.setAgendaView(AgendaView.DAY);
        return preference;
    }

    @Override
    protected void modify(UserClinicPreference preference) {
        preference.setAgendaView(AgendaView.WEEK);
    }

    @Override
    protected List<String> tablesToClean() {
        return List.of(table(), "clinic_membership");
    }
}
