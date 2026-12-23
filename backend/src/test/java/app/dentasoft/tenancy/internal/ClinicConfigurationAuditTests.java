package app.dentasoft.tenancy.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.groups.Tuple.tuple;

import app.dentasoft.TestPostgresConfiguration;
import app.dentasoft.TestSecurityContext;
import app.dentasoft.WithJwtUser;
import app.dentasoft.audit.AuditLogDatabase;
import app.dentasoft.audit.AuditLogDatabase.StoredEntry;
import app.dentasoft.tenancy.TenancyTestDatabase;
import app.dentasoft.tenancy.internal.ClinicConfiguration.ClinicChanges;
import app.dentasoft.tenancy.internal.ClinicConfiguration.SettingsChanges;
import app.dentasoft.tenancy.internal.ClinicConfiguration.SettingsDetails;
import app.dentasoft.tenancy.internal.ClinicOpeningHours.Slot;
import app.dentasoft.tenancy.internal.Locations.LocationData;
import app.dentasoft.tenancy.internal.Locations.LocationDetails;
import app.dentasoft.tenancy.persistence.ClinicSettings;
import app.dentasoft.tenancy.persistence.ClinicSettingsRepository;
import app.dentasoft.tenancy.persistence.HoursOfOperation;
import app.dentasoft.tenancy.persistence.HoursOfOperationRepository;
import app.dentasoft.tenancy.persistence.Location;
import app.dentasoft.tenancy.persistence.LocationRepository;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The clinic's configuration (M01-T06) is audited (M01-T07): every change of the clinic, its rooms and its opening
 * hours leaves an entry in {@code audit_log}, in the same transaction, and a change whose entry cannot be written does
 * not happen.
 */
class ClinicConfigurationAuditTests extends ClinicConfigurationTestBase {

    private static final UUID USER = UUID.fromString(WithJwtUser.DEFAULT_SUB);

    @Autowired
    private Locations locations;

    @Autowired
    private ClinicConfiguration configuration;

    @Autowired
    private ClinicOpeningHours openingHours;

    @Autowired
    private HoursOfOperationRepository hours;

    @Autowired
    private LocationRepository locationRepository;

    @Autowired
    private ClinicSettingsRepository settingsRepository;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void everyChangeOfARoomIsRecordedUnderItsClinic() throws SQLException {
        LocationDetails created = asClinicA(() -> locations.create(new LocationData("Gabinete 1", null)));
        LocationDetails renamed = asClinicA(
                () -> locations.update(created.id(), new LocationData("Gabinete 1 bis", null), created.version()));
        asClinicA(() -> locations.deactivate(created.id(), renamed.version()));

        List<StoredEntry> entries = AuditLogDatabase.entries(CLINIC_A, created.id());
        assertThat(entries).extracting(StoredEntry::action).containsExactly("CREATE", "UPDATE", "UPDATE");
        assertThat(entries).allSatisfy(entry -> {
            assertThat(entry.tenantId()).isEqualTo(CLINIC_A);
            assertThat(entry.entityType()).isEqualTo("LOCATION");
            assertThat(entry.entityId()).isEqualTo(created.id());
            assertThat(entry.outcome()).isEqualTo("SUCCESS");
            // The signed-in user acts, with the token's sub. No request here, so no request id either.
            assertThat(entry.actorType()).isEqualTo("USER");
            assertThat(entry.actorId()).isEqualTo(USER);
            assertThat(entry.requestId()).isNull();
            assertThat(entry.details()).isNull();
        });
        assertThat(AuditLogDatabase.entries(CLINIC_B, created.id())).isEmpty();
    }

    /** {@code created_by} keeps who created the room; {@code updated_by} follows whoever changed it last. */
    @Test
    void theAuditColumnsRecordTheUsersWhoMadeTheChanges() throws SQLException {
        UUID otherUser = UUID.fromString("0190a6e8-0000-7000-8000-00000000beef");
        LocationDetails created = asClinicA(() -> locations.create(new LocationData("Gabinete 2", null)));

        Location stored = storedLocation(created.id());
        assertThat(stored.getCreatedBy()).isEqualTo(USER);
        assertThat(stored.getUpdatedBy()).isEqualTo(USER);

        TestSecurityContext.runAs(
                otherUser,
                List.of("ADMIN_CLINICA"),
                () -> asClinicA(() ->
                        locations.update(created.id(), new LocationData("Gabinete 2 bis", null), created.version())));

        Location updated = storedLocation(created.id());
        assertThat(updated.getCreatedBy()).isEqualTo(USER);
        assertThat(updated.getUpdatedBy()).isEqualTo(otherUser);
        assertThat(AuditLogDatabase.entries(CLINIC_A, created.id()))
                .extracting(StoredEntry::actorType, StoredEntry::actorId)
                .containsExactly(tuple("USER", USER), tuple("USER", otherUser));
    }

    private Location storedLocation(UUID id) {
        return asClinicA(() ->
                transaction.execute(status -> locationRepository.findById(id).orElseThrow()));
    }

    @Test
    void changingTheClinicIsRecorded() throws SQLException {
        // The clinics of these tests keep their ids, and entries are never deleted: compare with what was there.
        int before = AuditLogDatabase.entries(CLINIC_A, CLINIC_A).size();
        long version = asClinicA(() -> configuration.clinic().version());

        asClinicA(() ->
                configuration.updateClinic(new ClinicChanges("Clínica A renombrada", "Atlantic/Canary", version)));

        List<StoredEntry> entries = AuditLogDatabase.entries(CLINIC_A, CLINIC_A);
        assertThat(entries.subList(before, entries.size())).singleElement().satisfies(entry -> {
            assertThat(entry.action()).isEqualTo("UPDATE");
            assertThat(entry.entityType()).isEqualTo("CLINIC");
        });
    }

    /** The settings were created by the set-up of these tests, through the same audited entity. */
    @Test
    void changingTheSettingsIsRecorded() throws SQLException {
        UUID settings = asClinicA(() -> transaction.execute(status -> settingsRepository.findAll().stream()
                .map(ClinicSettings::getId)
                .findFirst()
                .orElseThrow()));
        long version = asClinicA(() -> configuration.settings().version());

        asClinicA(() -> configuration.updateSettings(
                new SettingsChanges(45, null, null, null, null, null, null, null, version)));

        assertThat(AuditLogDatabase.entries(CLINIC_A, settings))
                .extracting(StoredEntry::action, StoredEntry::entityType)
                .containsExactly(tuple("CREATE", "CLINIC_SETTINGS"), tuple("UPDATE", "CLINIC_SETTINGS"));
    }

    /**
     * Every change of the retention period is recorded by the database with the period before and after, null being
     * the platform's minimum (V023): once, with no entry of the application's besides. Saving the other settings
     * records an ordinary update, without them.
     */
    @Test
    void everyChangeOfTheRetentionPeriodIsRecordedWithThePeriodBeforeAndAfter() throws SQLException {
        UUID settings = settingsId();
        long initial = asClinicA(() -> configuration.settings().version());

        long raised = asClinicA(() -> configuration
                .updateSettings(new SettingsChanges(
                        ClinicSettings.DEFAULT_APPOINTMENT_MINUTES, null, null, 15, null, null, null, null, initial))
                .version());
        long otherSettings = asClinicA(() -> configuration
                .updateSettings(new SettingsChanges(45, null, null, null, null, null, null, null, raised))
                .version());
        long raisedAgain = asClinicA(() -> configuration
                .updateSettings(new SettingsChanges(45, null, null, 20, null, null, null, null, otherSettings))
                .version());
        asClinicA(() -> configuration.resetRetention(raisedAgain));

        List<StoredEntry> entries = AuditLogDatabase.entries(CLINIC_A, settings);
        assertThat(entries)
                .extracting(StoredEntry::action, StoredEntry::details)
                .containsExactly(
                        tuple("CREATE", null),
                        tuple("UPDATE", retentionChanged("null", "15")),
                        tuple("UPDATE", null),
                        tuple("UPDATE", retentionChanged("15", "20")),
                        tuple("UPDATE", retentionChanged("20", "null")));
        assertThat(entries.subList(1, entries.size())).allSatisfy(entry -> {
            assertThat(entry.entityType()).isEqualTo("CLINIC_SETTINGS");
            assertThat(entry.actorType()).isEqualTo("USER");
            assertThat(entry.actorId()).isEqualTo(USER);
            assertThat(entry.outcome()).isEqualTo("SUCCESS");
        });
    }

    /**
     * Every change of the blocking period before destroying a blocked patient is recorded by the database with the
     * period before and after (V030, M04-T08); saving the settings without it keeps the stored one.
     */
    @Test
    void everyChangeOfTheBlockingPeriodIsRecordedWithThePeriodBeforeAndAfter() throws SQLException {
        UUID settings = settingsId();
        long initial = asClinicA(() -> configuration.settings().version());

        long set = asClinicA(() -> configuration
                .updateSettings(new SettingsChanges(
                        ClinicSettings.DEFAULT_APPOINTMENT_MINUTES, null, null, null, 6, null, null, null, initial))
                .version());
        long kept = asClinicA(() -> configuration
                .updateSettings(new SettingsChanges(45, null, null, null, null, null, null, null, set))
                .version());
        SettingsDetails changed = asClinicA(() ->
                configuration.updateSettings(new SettingsChanges(45, null, null, null, 24, null, null, null, kept)));

        assertThat(changed.erasureBlockingMonths()).isEqualTo(24);
        assertThat(AuditLogDatabase.entries(CLINIC_A, settings))
                .extracting(StoredEntry::action, StoredEntry::details)
                .containsExactly(
                        tuple("CREATE", null),
                        tuple("UPDATE", blockingChanged("null", "6")),
                        tuple("UPDATE", null),
                        tuple("UPDATE", blockingChanged("6", "24")));
    }

    /** Changing the period and other settings at once leaves one entry, the database's, with both periods. */
    @Test
    void changingThePeriodWithOtherSettingsIsRecordedOnce() throws SQLException {
        UUID settings = settingsId();
        long version = asClinicA(() -> configuration.settings().version());

        asClinicA(() -> configuration.updateSettings(
                new SettingsChanges(60, "recepcion@clinica-a.test", null, 20, null, null, null, null, version)));

        assertThat(AuditLogDatabase.entries(CLINIC_A, settings))
                .extracting(StoredEntry::action, StoredEntry::details)
                .containsExactly(tuple("CREATE", null), tuple("UPDATE", retentionChanged("null", "20")));
    }

    /** Resetting a period the clinic never set changes nothing, so nothing is recorded. */
    @Test
    void resettingNoPeriodRecordsNothing() throws SQLException {
        UUID settings = settingsId();
        long version = asClinicA(() -> configuration.settings().version());

        asClinicA(() -> configuration.resetRetention(version));

        assertThat(AuditLogDatabase.actions(CLINIC_A, settings)).containsExactly("CREATE");
    }

    /** A change of the period nobody can be named for is refused rather than left unrecorded. */
    @Test
    void aChangeOfThePeriodWithoutAUserIsRefused() throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsApplication()) {
            connection.setAutoCommit(false);
            try (PreparedStatement tenant =
                    connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
                tenant.setString(1, CLINIC_A.toString());
                tenant.execute();
            }
            try (PreparedStatement update = connection.prepareStatement(
                    "UPDATE clinic_settings SET retention_years = 10, version = version + 1")) {
                SQLException refused = catchThrowableOfType(SQLException.class, update::executeUpdate);

                assertThat(refused.getSQLState()).as("insufficient privilege").isEqualTo("42501");
            } finally {
                connection.rollback();
            }
        }
        assertThat(asClinicA(() -> configuration.settings().retentionYears())).isNull();
    }

    private UUID settingsId() {
        return asClinicA(() -> transaction.execute(status -> settingsRepository.findAll().stream()
                .map(ClinicSettings::getId)
                .findFirst()
                .orElseThrow()));
    }

    private static String blockingChanged(String before, String after) {
        return "{\"after\": " + after + ", \"before\": " + before
                + ", \"subtype\": \"CLINIC_ERASURE_BLOCKING_CHANGED\"}";
    }

    private static String retentionChanged(String before, String after) {
        return "{\"after\": " + after + ", \"before\": " + before + ", \"subtype\": \"CLINIC_RETENTION_CHANGED\"}";
    }

    /** Replacing the week deletes the old slots one by one, so each deletion is recorded too. */
    @Test
    void replacingTheOpeningHoursRecordsEverySlotCreatedAndDeleted() throws SQLException {
        asClinicA(() -> openingHours.replaceWeek(List.of(
                new Slot(DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(14, 0)),
                new Slot(DayOfWeek.MONDAY, LocalTime.of(16, 0), LocalTime.of(20, 0)))));
        List<UUID> first = slotIds();

        asClinicA(() -> openingHours.replaceWeek(
                List.of(new Slot(DayOfWeek.TUESDAY, LocalTime.of(9, 0), LocalTime.of(14, 0)))));
        List<UUID> second = slotIds();

        assertThat(first).hasSize(2);
        for (UUID slot : first) {
            assertThat(AuditLogDatabase.entries(CLINIC_A, slot))
                    .extracting(StoredEntry::action, StoredEntry::entityType)
                    .containsExactly(tuple("CREATE", "HOURS_OF_OPERATION"), tuple("DELETE", "HOURS_OF_OPERATION"));
        }
        assertThat(second)
                .singleElement()
                .satisfies(slot ->
                        assertThat(AuditLogDatabase.actions(CLINIC_A, slot)).containsExactly("CREATE"));
    }

    /** The entry is written in the change's transaction: when the change rolls back, its entry goes with it. */
    @Test
    void aRolledBackChangeLeavesNoEntry() throws SQLException {
        UUID id = asClinicA(() -> transaction.execute(status -> {
            UUID created =
                    locations.create(new LocationData("Gabinete efímero", null)).id();
            locationRepository.flush();
            // The entry was written inside this transaction, which is about to roll back.
            assertThat(auditInsertsInThisTransaction()).isPositive();
            status.setRollbackOnly();
            return created;
        }));

        assertThat(AuditLogDatabase.entries(CLINIC_A, id)).isEmpty();
        assertThat(TenancyTestDatabase.countRows("location", CLINIC_A)).isZero();
    }

    /** No change goes unrecorded: if the entry cannot be written, the change fails and nothing is stored. */
    @Test
    void aChangeWhoseEntryCannotBeWrittenFails() throws SQLException {
        AuditLogDatabase.withoutApplicationInsert(() -> assertThatThrownBy(
                        () -> asClinicA(() -> locations.create(new LocationData("Gabinete sin registro", null))))
                .isInstanceOf(RuntimeException.class));

        assertThat(TenancyTestDatabase.countRows("location", CLINIC_A)).isZero();
    }

    private List<UUID> slotIds() {
        return asClinicA(() -> transaction.execute(
                status -> hours.findAll().stream().map(HoursOfOperation::getId).toList()));
    }

    /** Rows inserted into {@code audit_log} by the current transaction, which only that transaction can see. */
    private long auditInsertsInThisTransaction() {
        return jdbc.sql("SELECT n_tup_ins FROM pg_stat_xact_user_tables WHERE relname = 'audit_log'")
                .query(Long.class)
                .single();
    }
}
