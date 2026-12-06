package es.crisbr.dentasoft.audit;

import static es.crisbr.dentasoft.TestPostgresConfiguration.APP_USER;
import static es.crisbr.dentasoft.TestPostgresConfiguration.connectAsOwner;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * {@code audit_log} as the owner sees it, with direct connections that do not go through the application: the
 * application cannot read the log (V004).
 *
 * <p>Entries can never be deleted, not even by the owner, so tests never clean the log: they look only at the entries
 * of the records they created, which have ids of their own.
 */
public final class AuditLogDatabase {

    /**
     * The columns the application may insert (V004): the database fills in the clinic and the time, and the details
     * are the platform's or a trigger's (V018).
     */
    public static final List<String> APPLICATION_INSERT_COLUMNS =
            List.of("id", "actor_type", "actor_id", "action", "entity_type", "entity_id", "outcome", "request_id");

    private AuditLogDatabase() {}

    /** One stored entry, without its id and time. */
    public record StoredEntry(
            UUID tenantId,
            String actorType,
            @Nullable UUID actorId,
            String action,
            String entityType,
            UUID entityId,
            String outcome,
            @Nullable UUID requestId,
            @Nullable String details) {}

    /** The entries about {@code entityId} stored under {@code clinic}, oldest first. */
    public static List<StoredEntry> entries(UUID clinic, UUID entityId) throws SQLException {
        try (Connection connection = connectAsOwner()) {
            setSessionClinic(connection, clinic);
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT tenant_id, actor_type, actor_id, action, entity_type, entity_id, outcome, request_id,"
                            + " details::text FROM audit_log WHERE entity_id = ? ORDER BY occurred_at, id")) {
                statement.setObject(1, entityId);
                try (ResultSet rows = statement.executeQuery()) {
                    List<StoredEntry> entries = new ArrayList<>();
                    while (rows.next()) {
                        entries.add(new StoredEntry(
                                rows.getObject(1, UUID.class),
                                rows.getString(2),
                                rows.getObject(3, UUID.class),
                                rows.getString(4),
                                rows.getString(5),
                                rows.getObject(6, UUID.class),
                                rows.getString(7),
                                rows.getObject(8, UUID.class),
                                rows.getString(9)));
                    }
                    return entries;
                }
            }
        }
    }

    /** The actions recorded about {@code entityId} under {@code clinic}, oldest first. */
    public static List<String> actions(UUID clinic, UUID entityId) throws SQLException {
        return entries(clinic, entityId).stream().map(StoredEntry::action).toList();
    }

    /**
     * Runs {@code action} while the application cannot write to the log, as when the database rejects an entry; the
     * privilege is given back afterwards, whatever happens, exactly as V004 grants it (column by column, which {@code
     * AuditLogDatabaseTests} pins). Tests run one at a time, so no other test sees it.
     */
    public static void withoutApplicationInsert(Runnable action) throws SQLException {
        try (Connection owner = connectAsOwner();
                Statement statement = owner.createStatement()) {
            statement.execute("REVOKE INSERT ON audit_log FROM " + APP_USER);
            try {
                action.run();
            } finally {
                statement.execute("GRANT INSERT (%s) ON audit_log TO %s"
                        .formatted(String.join(", ", APPLICATION_INSERT_COLUMNS), APP_USER));
            }
        }
    }

    /**
     * Stores an entry under {@code clinic}, as the application would, at the database's time: the time cannot be
     * chosen, so tests that read the log look only at what was written after they began.
     */
    public static void insertEntry(
            UUID clinic, String actorType, @Nullable UUID actorId, String action, String entityType, UUID entityId)
            throws SQLException {
        try (Connection connection = connectAsOwner()) {
            setSessionClinic(connection, clinic);
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO audit_log (id, actor_type, actor_id, action, entity_type, entity_id, outcome)"
                            + " VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, 'SUCCESS')")) {
                statement.setString(1, actorType);
                statement.setObject(2, actorId);
                statement.setString(3, action);
                statement.setString(4, entityType);
                statement.setObject(5, entityId);
                statement.executeUpdate();
            }
        }
    }

    /** Stores {@code count} entries of the system about {@code entityId}, at once. */
    public static void insertEntries(UUID clinic, int count, String entityType, UUID entityId) throws SQLException {
        try (Connection connection = connectAsOwner()) {
            setSessionClinic(connection, clinic);
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO audit_log (id, actor_type, action, entity_type, entity_id, outcome)"
                            + " SELECT gen_random_uuid(), 'SYSTEM', 'UPDATE', ?, ?, 'SUCCESS'"
                            + " FROM generate_series(1, ?)")) {
                statement.setString(1, entityType);
                statement.setObject(2, entityId);
                statement.setInt(3, count);
                statement.executeUpdate();
            }
        }
    }

    /** The database's clock, which sets the time of every entry. */
    public static Instant now() throws SQLException {
        try (Connection connection = connectAsOwner();
                Statement statement = connection.createStatement();
                ResultSet row = statement.executeQuery("SELECT clock_timestamp()")) {
            row.next();
            return row.getObject(1, OffsetDateTime.class).toInstant();
        }
    }

    static void setSessionClinic(Connection connection, UUID clinic) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, false)")) {
            statement.setString(1, clinic.toString());
            statement.execute();
        }
    }
}
