package app.dentasoft.scheduling;

import app.dentasoft.TestPostgresConfiguration;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

/**
 * Cancellations as they were stored before V034: without where they came from. V034 lets the ones that were there stay
 * and takes no new one, so this takes its constraint away, writes the row as the owner and puts the constraint back,
 * {@code NOT VALID} too, exactly as PostgreSQL describes it. {@code CancellationOriginMigrationTests} runs the real
 * migration over such a row.
 */
public final class OldCancellations {

    private static final String CONSTRAINT = "appointment_status_history_origin_required_check";

    private OldCancellations() {}

    /** Adds to the appointment's history a cancellation without origin, all in one transaction. */
    public static void insert(UUID clinic, UUID appointment) throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner()) {
            connection.setAutoCommit(false);
            try (PreparedStatement tenant =
                    connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
                tenant.setString(1, clinic.toString());
                tenant.execute();
            }
            try (Statement statement = connection.createStatement()) {
                String definition;
                try (ResultSet row = statement.executeQuery(
                        "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = '" + CONSTRAINT + "'")) {
                    row.next();
                    definition = row.getString(1);
                }
                statement.execute("ALTER TABLE appointment_status_history DROP CONSTRAINT " + CONSTRAINT);
                try (PreparedStatement insert = connection.prepareStatement(
                        "INSERT INTO appointment_status_history (id, tenant_id, appointment_id, from_status,"
                                + " to_status, created_at, updated_at)"
                                + " VALUES (gen_random_uuid(), ?, ?, 'SCHEDULED', 'CANCELLED', now(), now())")) {
                    insert.setObject(1, clinic);
                    insert.setObject(2, appointment);
                    insert.executeUpdate();
                }
                statement.execute(
                        "ALTER TABLE appointment_status_history ADD CONSTRAINT " + CONSTRAINT + " " + definition);
            }
            connection.commit();
        }
    }
}
