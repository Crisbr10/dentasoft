package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.tenancy.TenantContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The record numbers of the active clinic's patients («número de historia»), from its counter in {@code
 * patient_record_counter} (V017).
 *
 * <p>{@link #next} increments the counter and leaves its row locked until the caller's transaction ends: a second
 * admission in the same clinic waits, then gets the next number. If the admission fails, its rollback undoes the
 * increment, so no number is skipped.
 */
@Component
public class PatientRecordNumbers {

    private final JdbcClient jdbc;

    PatientRecordNumbers(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The next record number of the active clinic: 1 for its first patient. Only inside the admission's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long next() {
        return jdbc.sql("""
                        INSERT INTO patient_record_counter (tenant_id, last_value)
                        VALUES (:tenantId, 1)
                        ON CONFLICT (tenant_id) DO UPDATE SET last_value = patient_record_counter.last_value + 1
                        RETURNING last_value
                        """)
                .param("tenantId", TenantContext.current())
                .query(Long.class)
                .single();
    }
}
