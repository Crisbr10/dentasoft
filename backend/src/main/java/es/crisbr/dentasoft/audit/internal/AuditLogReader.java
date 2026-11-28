package es.crisbr.dentasoft.audit.internal;

import es.crisbr.dentasoft.audit.AuditAction;
import es.crisbr.dentasoft.audit.AuditActorType;
import es.crisbr.dentasoft.audit.AuditEntityType;
import es.crisbr.dentasoft.audit.AuditOutcome;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reads {@code audit_log} with SQL (V014): the module maps no entity to it, as only the database writes an entry's
 * clinic and time. Each read runs in a read-only transaction of its own, which begins with the active clinic, so Row
 * Level Security shows only that clinic's entries. Newest first.
 *
 * <p>The query is put together from fixed fragments, one per filter, and every value goes as a parameter.
 */
@Component
class AuditLogReader {

    private static final String COLUMNS = "SELECT id, occurred_at, actor_type, actor_id, action, entity_type,"
            + " entity_id, outcome, request_id FROM audit_log";

    private static final String ORDER = " ORDER BY occurred_at DESC, id DESC";

    private final JdbcClient jdbc;
    private final TransactionTemplate readOnly;

    AuditLogReader(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
    }

    /** An entry as stored. */
    record StoredEntry(
            UUID id,
            Instant occurredAt,
            AuditActorType actorType,
            @Nullable UUID actorId,
            AuditAction action,
            AuditEntityType entityType,
            UUID entityId,
            AuditOutcome outcome,
            @Nullable UUID requestId) {}

    /** One page of the entries that match, with their total. {@code pageable} is already bounded and unsorted. */
    Page<StoredEntry> page(AuditLogFilter filter, Pageable pageable) {
        Where where = Where.of(filter);
        return Objects.requireNonNull(readOnly.execute(status -> {
            long total = jdbc.sql("SELECT count(*) FROM audit_log" + where.sql())
                    .params(where.values())
                    .query(Long.class)
                    .single();
            List<StoredEntry> entries = jdbc.sql(COLUMNS + where.sql() + ORDER + " LIMIT :limit OFFSET :offset")
                    .params(where.values())
                    .param("limit", pageable.getPageSize())
                    .param("offset", pageable.getOffset())
                    .query(AuditLogReader::entry)
                    .list();
            return new PageImpl<>(entries, pageable, total);
        }));
    }

    /** The first {@code limit} entries that match, newest first. */
    List<StoredEntry> first(AuditLogFilter filter, int limit) {
        Where where = Where.of(filter);
        return Objects.requireNonNull(
                readOnly.execute(status -> jdbc.sql(COLUMNS + where.sql() + ORDER + " LIMIT :limit")
                        .params(where.values())
                        .param("limit", limit)
                        .query(AuditLogReader::entry)
                        .list()));
    }

    private static StoredEntry entry(ResultSet row, int rowNumber) throws SQLException {
        return new StoredEntry(
                row.getObject("id", UUID.class),
                row.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                AuditActorType.valueOf(row.getString("actor_type")),
                row.getObject("actor_id", UUID.class),
                AuditAction.valueOf(row.getString("action")),
                AuditEntityType.valueOf(row.getString("entity_type")),
                row.getObject("entity_id", UUID.class),
                AuditOutcome.valueOf(row.getString("outcome")),
                row.getObject("request_id", UUID.class));
    }

    /** The {@code WHERE} clause of a filter, from fixed fragments, and the values of its parameters. */
    private record Where(String sql, Map<String, Object> values) {

        static Where of(AuditLogFilter filter) {
            StringBuilder sql = new StringBuilder();
            Map<String, Object> values = new LinkedHashMap<>();
            add(sql, values, "actor_id = :actorId", "actorId", filter.actorId());
            add(sql, values, "action = :action", "action", name(filter.action()));
            add(sql, values, "entity_type = :entityType", "entityType", name(filter.entityType()));
            add(sql, values, "occurred_at >= :from", "from", utc(filter.from()));
            add(sql, values, "occurred_at < :to", "to", utc(filter.to()));
            return new Where(sql.toString(), values);
        }

        private static void add(
                StringBuilder sql, Map<String, Object> values, String condition, String name, @Nullable Object value) {
            if (value != null) {
                sql.append(sql.isEmpty() ? " WHERE " : " AND ").append(condition);
                values.put(name, value);
            }
        }

        private static @Nullable String name(@Nullable Enum<?> value) {
            return value == null ? null : value.name();
        }

        private static @Nullable OffsetDateTime utc(@Nullable Instant instant) {
            return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
        }
    }
}
