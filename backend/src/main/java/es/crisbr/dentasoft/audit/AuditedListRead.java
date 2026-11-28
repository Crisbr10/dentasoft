package es.crisbr.dentasoft.audit;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Records a read of a list of the active clinic's records in {@code audit_log}, as one entry whose id is the clinic's
 * ({@link AuditService#recordListRead}): which records the list held is not stored, as the filters that chose them
 * may be personal data.
 *
 * <p>The same rules as {@link AuditedRead}: the entry is written once the method has returned, outside {@code
 * @PreAuthorize} and {@code @Transactional}, in a transaction of its own; if it cannot be written, the method throws
 * and its result is never returned; and a read that {@code @PreAuthorize} denies is recorded as {@link
 * AuditOutcome#DENIED}.
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface AuditedListRead {

    AuditEntityType value();
}
