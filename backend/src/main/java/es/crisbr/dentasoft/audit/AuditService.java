package es.crisbr.dentasoft.audit;

import es.crisbr.dentasoft.audit.internal.AuditEntry;
import es.crisbr.dentasoft.audit.internal.AuditLogWriter;
import es.crisbr.dentasoft.audit.internal.ChangeDescriptions;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Records reads in {@code audit_log}, for the cases {@link AuditedRead} and {@link AuditedListRead} do not fit. Changes need nothing: {@link AuditedEntity} records them.
 *
 * <p>Every entry is written in a read-write transaction of its own, so it works after a read-only one, which cannot
 * insert. The transaction begins with the active clinic, as every transaction does ({@code TenantAwareJpaDialect}),
 * and the entry is stored under it; without an active clinic it fails. A failure always reaches the caller, which
 * must not hand out what it read.
 *
 * <p>Call it after the read's own transaction has ended. From inside an open transaction it still works ({@code
 * REQUIRES_NEW}), but that transaction keeps its connection while this one takes another (ADR 0012).
 */
@Service
public class AuditService {

    private final AuditLogWriter writer = new AuditLogWriter();
    private final JdbcTemplate jdbc;
    private final TransactionTemplate ownTransaction;

    AuditService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * What the next change of {@code entityId} of type {@code entityType}, an {@link AuditedEntity}, means: its entry
     * in {@code audit_log}, written when Hibernate flushes that change in this same transaction, carries {@code
     * details}. If the entity does not change after all, nothing is recorded and the description is forgotten when
     * the transaction ends.
     *
     * @throws IllegalStateException without an active transaction
     */
    public void describeChange(AuditEntityType entityType, UUID entityId, AuditDetails details) {
        ChangeDescriptions.describe(entityType, entityId, details);
    }

    /** {@code entityId} of type {@code entityType} was read. */
    public void recordRead(AuditEntityType entityType, UUID entityId) {
        record(AuditEntry.of(AuditAction.READ, entityType, entityId, AuditOutcome.SUCCESS));
    }

    /** Reading {@code entityId} of type {@code entityType} was attempted and denied. */
    public void recordDeniedRead(AuditEntityType entityType, UUID entityId) {
        record(AuditEntry.of(AuditAction.READ, entityType, entityId, AuditOutcome.DENIED));
    }

    /**
     * A list of records of type {@code entityType} of the active clinic was read: the entry's id is the clinic's, as
     * the list belongs to it (M01-T09).
     */
    public void recordListRead(AuditEntityType entityType) {
        recordForActiveClinic(entityType, AuditOutcome.SUCCESS);
    }

    /** Reading a list of records of type {@code entityType} of the active clinic was attempted and denied. */
    public void recordDeniedListRead(AuditEntityType entityType) {
        recordForActiveClinic(entityType, AuditOutcome.DENIED);
    }

    private void recordForActiveClinic(AuditEntityType entityType, AuditOutcome outcome) {
        ownTransaction.executeWithoutResult(status -> jdbc.execute((ConnectionCallback<Void>) connection -> {
            writer.write(connection, AuditEntry.of(AuditAction.READ, entityType, activeClinic(connection), outcome));
            return null;
        }));
    }

    /** The clinic the transaction began with, which is also the one the entry is stored under. */
    private static UUID activeClinic(Connection connection) throws SQLException {
        try (PreparedStatement statement =
                        connection.prepareStatement("SELECT NULLIF(current_setting('app.tenant_id', true), '')::uuid");
                ResultSet row = statement.executeQuery()) {
            row.next();
            UUID clinic = row.getObject(1, UUID.class);
            if (clinic == null) {
                throw new IllegalStateException("No active clinic to record a list read under");
            }
            return clinic;
        }
    }

    private void record(AuditEntry entry) {
        ownTransaction.executeWithoutResult(status -> jdbc.execute((ConnectionCallback<Void>) connection -> {
            writer.write(connection, entry);
            return null;
        }));
    }
}
