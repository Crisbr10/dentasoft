package app.dentasoft.patients.persistence;

import app.dentasoft.tenancy.TenantContext;
import app.dentasoft.tenancy.TenantIsolationTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.jdbc.core.simple.JdbcClient;

/** A clinic never reads nor changes another clinic's rows of {@code patient_erasure} (V030, M04-T08). */
class PatientErasureIsolationTests extends TenantIsolationTest<PatientErasure> {

    /** Admitted in 2005 and never seen again: with 15 years, due since 2020. */
    private static final Instant ADMITTED = Instant.parse("2005-01-01T10:00:00Z");

    private static final UUID USER = UUID.fromString("5f0c2b1e-0000-4000-8000-00000000e9a1");

    @Autowired
    private PatientErasureRepository erasures;

    @Autowired
    private JdbcClient jdbc;

    @Override
    protected JpaRepository<PatientErasure, UUID> repository() {
        return erasures;
    }

    @Override
    protected String table() {
        return "patient_erasure";
    }

    /**
     * Its patient first, in the same clinic and transaction, written with an old admission: the database only records
     * the block of a patient whose retention period has expired, and the application stamps every row with the
     * current time.
     */
    @Override
    protected PatientErasure newEntity(int n) {
        UUID patient = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO patient (id, tenant_id, record_number, given_name, family_name, name_search,
                                             created_at, updated_at)
                        VALUES (?, ?, ?, 'Paciente', 'Prueba', 'paciente prueba', ?, now())""")
                .params(patient, TenantContext.current(), 900 + n, Timestamp.from(ADMITTED))
                .update();
        return new PatientErasure(patient, LocalDate.parse("2005-01-01"), 15, LocalDate.parse("2020-01-01"));
    }

    /** The database records who blocked the patient, from the transaction's user. */
    @Override
    protected PatientErasure save(PatientErasure erasure) {
        jdbc.sql("SELECT set_config('app.user_id', ?, true)")
                .param(USER.toString())
                .query()
                .singleValue();
        return erasures.saveAndFlush(erasure);
    }

    /** A record has nothing the application may change (no UPDATE grant): only the JPQL update is tried. */
    @Override
    protected void modify(PatientErasure erasure) {}

    @Override
    protected List<String> tablesToClean() {
        return List.of(table(), "patient");
    }
}
