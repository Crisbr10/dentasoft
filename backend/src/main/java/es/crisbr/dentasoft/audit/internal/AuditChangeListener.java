package es.crisbr.dentasoft.audit.internal;

import es.crisbr.dentasoft.audit.AuditAction;
import es.crisbr.dentasoft.audit.AuditEntityType;
import es.crisbr.dentasoft.audit.AuditOutcome;
import es.crisbr.dentasoft.audit.AuditedEntity;
import es.crisbr.dentasoft.audit.RecordedByDatabase;
import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.event.spi.PostDeleteEvent;
import org.hibernate.event.spi.PostDeleteEventListener;
import org.hibernate.event.spi.PostInsertEvent;
import org.hibernate.event.spi.PostInsertEventListener;
import org.hibernate.event.spi.PostUpdateEvent;
import org.hibernate.event.spi.PostUpdateEventListener;
import org.hibernate.persister.entity.EntityPersister;

/**
 * Records the inserts, updates and deletes of {@link AuditedEntity} entities right after Hibernate writes each one,
 * during the flush: same connection, same transaction. If the entry cannot be written the flush fails, and the change
 * with it; if the transaction rolls back later, the entry goes too.
 *
 * <p>An update that changes a {@link RecordedByDatabase} field gets no entry here: a trigger records it, with the values
 * before and after.
 *
 * <p>It sees only what Hibernate writes entity by entity: neither bulk JPQL nor native SQL (see {@link AuditedEntity}).
 */
final class AuditChangeListener implements PostInsertEventListener, PostUpdateEventListener, PostDeleteEventListener {

    private static final ClassValue<Optional<AuditEntityType>> AUDITED = new ClassValue<>() {
        @Override
        protected Optional<AuditEntityType> computeValue(Class<?> type) {
            return Optional.ofNullable(type.getAnnotation(AuditedEntity.class)).map(AuditedEntity::value);
        }
    };

    /** The names of each class's {@link RecordedByDatabase} fields, its superclasses' included. */
    private static final ClassValue<Set<String>> RECORDED_BY_DATABASE = new ClassValue<>() {
        @Override
        protected Set<String> computeValue(Class<?> type) {
            Set<String> names = new HashSet<>();
            for (Class<?> current = type; current != null; current = current.getSuperclass()) {
                for (Field field : current.getDeclaredFields()) {
                    if (field.isAnnotationPresent(RecordedByDatabase.class)) {
                        names.add(field.getName());
                    }
                }
            }
            return Set.copyOf(names);
        }
    };

    private final AuditLogWriter writer;

    AuditChangeListener(AuditLogWriter writer) {
        this.writer = writer;
    }

    @Override
    public void onPostInsert(PostInsertEvent event) {
        record(event.getPersister(), event.getSession(), event.getId(), AuditAction.CREATE);
    }

    @Override
    public void onPostUpdate(PostUpdateEvent event) {
        if (changesFieldRecordedByDatabase(event)) {
            return;
        }
        record(event.getPersister(), event.getSession(), event.getId(), AuditAction.UPDATE);
    }

    @Override
    public void onPostDelete(PostDeleteEvent event) {
        record(event.getPersister(), event.getSession(), event.getId(), AuditAction.DELETE);
    }

    /**
     * Whether the update changes a {@link RecordedByDatabase} field. Without the state before it cannot tell, and the
     * entry is written: at worst the change is recorded twice, never not at all.
     */
    private static boolean changesFieldRecordedByDatabase(PostUpdateEvent event) {
        Set<String> recorded = RECORDED_BY_DATABASE.get(event.getPersister().getMappedClass());
        Object[] before = event.getOldState();
        if (recorded.isEmpty() || before == null) {
            return false;
        }
        String[] names = event.getPersister().getPropertyNames();
        Object[] after = event.getState();
        for (int i = 0; i < names.length; i++) {
            if (recorded.contains(names[i]) && !Objects.deepEquals(before[i], after[i])) {
                return true;
            }
        }
        return false;
    }

    private void record(
            EntityPersister persister, SharedSessionContractImplementor session, Object id, AuditAction action) {
        Optional<AuditEntityType> type = AUDITED.get(persister.getMappedClass());
        if (type.isEmpty()) {
            return;
        }
        AuditEntry entry = AuditEntry.of(action, type.get(), (UUID) id, AuditOutcome.SUCCESS);
        session.doWork(connection -> writer.write(connection, entry));
    }
}
