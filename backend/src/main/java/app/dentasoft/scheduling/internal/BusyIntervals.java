package app.dentasoft.scheduling.internal;

import app.dentasoft.scheduling.BlockScope;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What is already taken in an interval, in one query (M06-T03, ADR 0040): the appointments that keep their slot, of the
 * given practitioners or in the given room, and the blocks of those practitioners, of that room or of the whole clinic.
 *
 * <p>Native SQL with parameters, so Row Level Security keeps it to the active clinic. It also counts the appointments
 * of blocked patients, which the entity hides ({@code @SQLRestriction}, M04-T08): they still take their slot in the
 * database, so a search that left them out would offer a slot the booking then refuses. It reads only identifiers and
 * times, never anything about a patient.
 */
@Component
class BusyIntervals {

    private static final String SQL = """
            SELECT 'APPOINTMENT' AS kind, practitioner_role_id, location_id, starts_at, ends_at
              FROM appointment
             WHERE status NOT IN ('CANCELLED', 'NO_SHOW')
               AND starts_at < :to AND ends_at > :from
               AND (practitioner_role_id = ANY(:practitioners) OR location_id = :room)
            UNION ALL
            SELECT scope AS kind, practitioner_role_id, location_id, starts_at, ends_at
              FROM availability_block
             WHERE deleted_at IS NULL
               AND starts_at < :to AND ends_at > :from
               AND (scope = 'CLINIC' OR practitioner_role_id = ANY(:practitioners) OR location_id = :room)
            """;

    private final JdbcClient jdbc;

    BusyIntervals(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @param room the room asked for; {@code null} for none, and then no room's appointments nor blocks are read
     */
    List<Taken> between(Instant from, Instant to, Collection<UUID> practitioners, @Nullable UUID room) {
        return jdbc.sql(SQL)
                .param("from", OffsetDateTime.ofInstant(from, ZoneOffset.UTC))
                .param("to", OffsetDateTime.ofInstant(to, ZoneOffset.UTC))
                .param("practitioners", practitioners.toArray(UUID[]::new))
                // A typed null: "location_id = NULL" matches nothing.
                .param("room", room, Types.OTHER)
                .query(BusyIntervals::taken)
                .list();
    }

    private static Taken taken(ResultSet row, int rowNumber) throws SQLException {
        String kind = row.getString("kind");
        return new Taken(
                "APPOINTMENT".equals(kind) ? null : BlockScope.valueOf(kind),
                row.getObject("practitioner_role_id", UUID.class),
                row.getObject("location_id", UUID.class),
                row.getObject("starts_at", OffsetDateTime.class).toInstant(),
                row.getObject("ends_at", OffsetDateTime.class).toInstant());
    }

    /**
     * A taken interval, whose end is not included.
     *
     * @param blockScope {@code null} for an appointment
     */
    record Taken(
            @Nullable BlockScope blockScope,
            @Nullable UUID practitionerRoleId,
            @Nullable UUID locationId,
            Instant startsAt,
            Instant endsAt) {}
}
