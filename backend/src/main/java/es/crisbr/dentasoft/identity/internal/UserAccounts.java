package es.crisbr.dentasoft.identity.internal;

import es.crisbr.dentasoft.identity.ClinicRole;
import es.crisbr.dentasoft.identity.InterfaceLanguage;
import es.crisbr.dentasoft.shared.CurrentUser;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The account and memberships of the signed-in user ({@code user_account}, {@code clinic_membership}, V007), with SQL:
 * Hibernate filters every query on memberships by the active clinic, and these are read before there is one. Row Level
 * Security limits both tables to the user's own rows ({@code app.user_id}), whatever the SQL asks for.
 */
@Service
@PreAuthorize("isAuthenticated()")
public class UserAccounts {

    private final JdbcClient jdbc;

    UserAccounts(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** One of the user's active memberships. */
    public record ActiveMembership(UUID clinicId, Set<ClinicRole> roles) {}

    /** One of the user's invitations they have not accepted yet. */
    public record PendingInvitation(UUID membershipId, UUID clinicId, Set<ClinicRole> roles) {}

    /**
     * Creates the account of the signed-in user on their first access, with nothing but the Keycloak user ID. Two first
     * requests at the same time both succeed: the second insert finds the row and does nothing.
     *
     * @return whether the account was created by this call
     */
    @Transactional
    public boolean registerCurrentUser() {
        UUID user = CurrentUser.id().orElseThrow(() -> new IllegalStateException("No signed-in user to register"));
        return jdbc.sql("INSERT INTO user_account (id, status, created_at, created_by, updated_at, updated_by)"
                                + " VALUES (:id, 'ACTIVE', now(), :id, now(), :id) ON CONFLICT (id) DO NOTHING")
                        .param("id", user)
                        .update()
                == 1;
    }

    /**
     * The signed-in user's active memberships, in every clinic, once accepted. Empty when the account is disabled or
     * missing: such a user belongs to no clinic.
     */
    @Transactional(readOnly = true)
    public List<ActiveMembership> activeMembershipsOfCurrentUser() {
        UUID user = CurrentUser.id().orElseThrow(() -> new IllegalStateException("No signed-in user"));
        return jdbc.sql("SELECT m.tenant_id, m.roles FROM clinic_membership m"
                        + " JOIN user_account u ON u.id = m.user_id"
                        + " WHERE m.user_id = :user AND m.active AND m.accepted_at IS NOT NULL AND u.status = 'ACTIVE'")
                .param("user", user)
                .query((row, rowNumber) -> new ActiveMembership(row.getObject("tenant_id", UUID.class), roles(row)))
                .list();
    }

    /**
     * The signed-in user's invitations they have not accepted yet, in every clinic: active memberships without
     * {@code accepted_at}. Empty when the account is disabled or missing.
     */
    @Transactional(readOnly = true)
    public List<PendingInvitation> pendingInvitationsOfCurrentUser() {
        UUID user = CurrentUser.id().orElseThrow(() -> new IllegalStateException("No signed-in user"));
        return jdbc.sql("SELECT m.id, m.tenant_id, m.roles FROM clinic_membership m"
                        + " JOIN user_account u ON u.id = m.user_id"
                        + " WHERE m.user_id = :user AND m.active AND m.accepted_at IS NULL AND u.status = 'ACTIVE'")
                .param("user", user)
                .query((row, rowNumber) -> new PendingInvitation(
                        row.getObject("id", UUID.class), row.getObject("tenant_id", UUID.class), roles(row)))
                .list();
    }

    /**
     * The signed-in user's roles in {@code clinicId}, if they have an active membership there that they have accepted
     * and their account is active. Row Level Security only shows the user's own memberships, so another user's never
     * counts. Read on every request, so a change of roles counts from the user's next request.
     */
    @Transactional(readOnly = true)
    public Optional<Set<ClinicRole>> activeRolesIn(UUID clinicId) {
        UUID user = CurrentUser.id().orElseThrow(() -> new IllegalStateException("No signed-in user"));
        return jdbc.sql("SELECT m.roles FROM clinic_membership m"
                        + " JOIN user_account u ON u.id = m.user_id"
                        + " WHERE m.user_id = :user AND m.tenant_id = :clinic AND m.active AND m.accepted_at IS NOT NULL"
                        + " AND u.status = 'ACTIVE'")
                .param("user", user)
                .param("clinic", clinicId)
                .query((row, rowNumber) -> roles(row))
                .optional();
    }

    /** The interface language the signed-in user chose; empty if they have not, or their account does not exist. */
    @Transactional(readOnly = true)
    public Optional<InterfaceLanguage> languageOfCurrentUser() {
        UUID user = CurrentUser.id().orElseThrow(() -> new IllegalStateException("No signed-in user"));
        return jdbc.sql("SELECT language FROM user_account WHERE id = :user AND language IS NOT NULL")
                .param("user", user)
                .query((row, rowNumber) -> InterfaceLanguage.valueOf(row.getString("language")))
                .optional();
    }

    /**
     * Sets the signed-in user's interface language, or clears it with {@code null} to follow the clinic's. Only the
     * language: nothing else of the account may change (V015). Last write wins, as nothing else depends on it.
     */
    @Transactional
    public void setLanguageOfCurrentUser(@Nullable InterfaceLanguage language) {
        UUID user = CurrentUser.id().orElseThrow(() -> new IllegalStateException("No signed-in user"));
        jdbc.sql("UPDATE user_account SET language = :language, updated_at = now(), updated_by = :user,"
                        + " version = version + 1 WHERE id = :user")
                .param("language", language == null ? null : language.name())
                .param("user", user)
                .update();
    }

    /** {@code roles} of the row: never empty (V018). */
    private static Set<ClinicRole> roles(ResultSet row) throws SQLException {
        Array array = row.getArray("roles");
        try {
            String[] names = (String[]) array.getArray();
            return ClinicRole.setOf(
                    Arrays.stream(names).map(ClinicRole::valueOf).toList());
        } finally {
            array.free();
        }
    }
}
