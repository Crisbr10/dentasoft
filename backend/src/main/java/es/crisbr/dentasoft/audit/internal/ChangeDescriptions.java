package es.crisbr.dentasoft.audit.internal;

import es.crisbr.dentasoft.audit.AuditDetails;
import es.crisbr.dentasoft.audit.AuditEntityType;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * What the next change of an audited entity meant, for {@link AuditChangeListener} to store with the entry it writes
 * when Hibernate flushes that change: one entry per change, with its details, instead of a second entry beside it.
 *
 * <p>Bound to the current transaction and forgotten when it ends, so a description whose change was never flushed
 * (the entity did not change after all) never reaches another transaction.
 */
public final class ChangeDescriptions {

    private static final Object KEY = new Object();

    private ChangeDescriptions() {}

    /**
     * {@code details} for the next insert or update of {@code entityId} of type {@code entityType} in this transaction.
     *
     * @throws IllegalStateException without an active transaction: the change could not be recorded with it
     */
    public static void describe(AuditEntityType entityType, UUID entityId, AuditDetails details) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("A change is described inside the transaction that makes it");
        }
        descriptions().put(new Key(entityType, entityId), details);
    }

    /** The description of this change of {@code entityId}, if there is one; it is used once. */
    static @Nullable AuditDetails take(AuditEntityType entityType, UUID entityId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return null;
        }
        @SuppressWarnings("unchecked")
        Map<Key, AuditDetails> bound = (Map<Key, AuditDetails>) TransactionSynchronizationManager.getResource(KEY);
        return bound == null ? null : bound.remove(new Key(entityType, entityId));
    }

    private static Map<Key, AuditDetails> descriptions() {
        @SuppressWarnings("unchecked")
        Map<Key, AuditDetails> bound = (Map<Key, AuditDetails>) TransactionSynchronizationManager.getResource(KEY);
        if (bound != null) {
            return bound;
        }
        Map<Key, AuditDetails> created = new HashMap<>();
        TransactionSynchronizationManager.bindResource(KEY, created);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                TransactionSynchronizationManager.unbindResourceIfPossible(KEY);
            }
        });
        return created;
    }

    private record Key(AuditEntityType entityType, UUID entityId) {}
}
