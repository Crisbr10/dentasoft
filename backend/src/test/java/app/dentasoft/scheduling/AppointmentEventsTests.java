package app.dentasoft.scheduling;

import static app.dentasoft.scheduling.AgendaFixture.CLINIC_A;
import static app.dentasoft.scheduling.AgendaFixture.TEN;
import static app.dentasoft.scheduling.AgendaFixture.assertConflict;
import static app.dentasoft.scheduling.AgendaFixture.special;
import static app.dentasoft.scheduling.AgendaFixture.with;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;
import static org.awaitility.Awaitility.await;

import app.dentasoft.IntegrationTest;
import app.dentasoft.TestPostgresConfiguration;
import app.dentasoft.scheduling.AppointmentEvent.AppointmentCancelled;
import app.dentasoft.scheduling.AppointmentEvent.AppointmentCreated;
import app.dentasoft.scheduling.AppointmentEvent.AppointmentFulfilled;
import app.dentasoft.scheduling.AppointmentEvent.AppointmentMoved;
import app.dentasoft.shared.internal.EventPublicationRetries;
import java.lang.reflect.RecordComponent;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.modulith.events.config.StalenessProperties;
import org.springframework.modulith.events.core.EventPublicationRegistry;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/**
 * The appointment events and their registry (M06-T02, ADR 0038): what is published, that a stored event only carries
 * identifiers, that it is given again after a failure, and that nothing of it stays once it is done.
 */
@IntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class AppointmentEventsTests {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private AppointmentEventsProbe probe;

    @Autowired
    private EventPublicationRetries retries;

    @Autowired
    private EventPublicationRegistry registry;

    /** The one of {@code application.yml}. */
    @Autowired
    private StalenessProperties staleness;

    @Autowired
    private JsonMapper json;

    private AgendaFixture agenda;

    @BeforeEach
    void seed() throws SQLException {
        agenda = new AgendaFixture(mvc, context);
        agenda.seed();
        // The other tests of this context share the probe: what they published has to be over first.
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(stored()).isEmpty());
        probe.received().clear();
    }

    @AfterEach
    void deleteData() throws SQLException {
        probe.failing(false);
        try (Connection connection = TestPostgresConfiguration.connectAsOwner();
                PreparedStatement statement = connection.prepareStatement(
                        "DELETE FROM event_publication WHERE listener_id LIKE '%AppointmentEventsProbe%'")) {
            statement.executeUpdate();
        }
        agenda.delete();
    }

    @Test
    void everyChangeThatOthersNeedHasItsEvent() throws SQLException {
        String id = agenda.booked(agenda.booking(TEN));
        assertThat(agenda.move(id, 0, agenda.slot(TEN.plusSeconds(3600)))).hasStatusOk();
        // Neither the room alone nor a status in between.
        assertThat(agenda.assignRoom(id, 1, agenda.otherRoom)).hasStatusOk();
        assertThat(agenda.changeStatus(id, 2, "ARRIVED")).hasStatusOk();
        assertThat(agenda.changeStatus(id, 3, "IN_PROGRESS")).hasStatusOk();
        assertThat(agenda.changeStatus(id, 4, "FULFILLED")).hasStatusOk();
        String cancelled = agenda.booked(agenda.booking(TEN));
        agenda.through(cancelled, "CANCELLED");

        await().atMost(TIMEOUT).until(() -> probe.received().size() >= 5);
        assertThat(probe.received())
                .containsExactlyInAnyOrder(
                        new AppointmentCreated(CLINIC_A, UUID.fromString(id)),
                        new AppointmentMoved(CLINIC_A, UUID.fromString(id)),
                        new AppointmentFulfilled(CLINIC_A, UUID.fromString(id)),
                        new AppointmentCreated(CLINIC_A, UUID.fromString(cancelled)),
                        new AppointmentCancelled(CLINIC_A, UUID.fromString(cancelled), CancellationOrigin.AGENDA));
        // Nothing accumulates: the next run of the retries deletes the finished ones.
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(stored()).isEmpty());
        assertThat(finished()).isPositive();
        retries.deleteCompleted();
        assertThat(finished()).isZero();
    }

    @Test
    void aRefusedAppointmentPublishesNothing() throws SQLException {
        agenda.booked(agenda.booking(TEN));
        await().atMost(TIMEOUT).until(() -> probe.received().size() == 1 && stored().isEmpty());
        probe.failing(true);

        assertConflict(agenda.book(agenda.booking(TEN)), "appointment-room-busy");

        assertThat(stored()).isEmpty();
    }

    /** The stored row is the whole event: the two identifiers, and nothing of the appointment. */
    @Test
    void aFailedEventIsKeptWithOnlyIdentifiersAndGivenAgain(CapturedOutput output) throws SQLException {
        probe.failing(true);
        Map<String, Object> body = special(agenda.booking(TEN));
        String id =
                agenda.booked(with(with(body, "reason", "Motivo inventado Tapir"), "notes", "Nota inventada Tapir"));

        await().atMost(TIMEOUT)
                .untilAsserted(() ->
                        assertThat(stored()).extracting(Publication::status).containsExactly("FAILED"));
        Publication failed = stored().getFirst();
        assertThat(failed.type()).isEqualTo(AppointmentCreated.class.getName());
        assertThat(json.readValue(failed.event(), Map.class))
                .isEqualTo(Map.of("clinicId", CLINIC_A.toString(), "appointmentId", id));
        assertThat(probe.received()).isEmpty();

        probe.failing(false);
        retries.retry();

        await().atMost(TIMEOUT)
                .untilAsserted(() -> assertThat(probe.received())
                        .containsExactly(new AppointmentCreated(CLINIC_A, UUID.fromString(id))));
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(stored()).isEmpty());
        // Spring Modulith logs a failed listener's message at INFO: that logger is off.
        assertThat(output.getAll())
                .contains(AppointmentEventsProbe.class.getName() + ".on")
                .doesNotContain(AppointmentEventsProbe.MESSAGE);
    }

    /**
     * An event is not retried for ever, and one that is given up never disappears: its row is the only trace of what
     * was not done.
     */
    @Test
    void anEventThatAlwaysFailsIsAbandonedAndItsRowStays() throws SQLException {
        probe.failing(true);
        agenda.booked(agenda.booking(TEN));
        for (int attempt = 1; attempt <= 10; attempt++) {
            awaitStored("FAILED", attempt);
            retries.retry();
        }
        awaitStored("ABANDONED", 11);

        // Nothing gives it again by itself, nor deletes it, even if the listener works by then.
        probe.failing(false);
        retries.deleteCompleted();
        retries.retry();

        await().during(Duration.ofSeconds(1))
                .atMost(TIMEOUT)
                .until(() -> probe.received().isEmpty());
        awaitStored("ABANDONED", 11);
    }

    /** A replica that stopped in the middle leaves its event under way: after 30 minutes it counts as failed. */
    @ParameterizedTest
    @ValueSource(strings = {"PUBLISHED", "PROCESSING", "RESUBMITTED"})
    void anEventLeftHalfwayIsGivenAgain(String status) throws SQLException {
        probe.failing(true);
        String id = agenda.booked(agenda.booking(TEN));
        awaitStored("FAILED", 1);
        probe.failing(false);

        leaveUnderWay(status, Duration.ofMinutes(29));
        registry.markStalePublicationsFailed(staleness);
        awaitStored(status, 1);

        leaveUnderWay(status, Duration.ofMinutes(31));
        registry.markStalePublicationsFailed(staleness);
        retries.retry();

        await().atMost(TIMEOUT)
                .untilAsserted(() -> assertThat(probe.received())
                        .containsExactly(new AppointmentCreated(CLINIC_A, UUID.fromString(id))));
    }

    private static void awaitStored(String status, int attempts) {
        await().atMost(TIMEOUT)
                .untilAsserted(() -> assertThat(stored())
                        .extracting(Publication::status, Publication::attempts)
                        .containsExactly(tuple(status, attempts)));
    }

    private static void leaveUnderWay(String status, Duration since) throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner();
                PreparedStatement statement = connection.prepareStatement("UPDATE event_publication SET status = ?,"
                        + " publication_date = now() - make_interval(secs => ?),"
                        + " last_resubmission_date = now() - make_interval(secs => ?)"
                        + " WHERE listener_id LIKE '%AppointmentEventsProbe%' AND status <> 'COMPLETED'")) {
            statement.setString(1, status);
            statement.setDouble(2, since.toSeconds());
            statement.setDouble(3, since.toSeconds());
            assertThat(statement.executeUpdate()).isEqualTo(1);
        }
    }

    /**
     * The table has no clinic nor isolation: no appointment event may ever carry anything but identifiers, and where a
     * cancellation came from, a closed code (M04-T10).
     */
    @Test
    void everyAppointmentEventIsMadeOfIdentifiers() {
        assertThat(AppointmentEvent.class.getPermittedSubclasses()).hasSize(4).allSatisfy(event -> {
            List<Tuple> components =
                    new ArrayList<>(List.of(tuple("clinicId", UUID.class), tuple("appointmentId", UUID.class)));
            if (event == AppointmentCancelled.class) {
                components.add(tuple("origin", CancellationOrigin.class));
            }
            assertThat(event.getRecordComponents())
                    .extracting(RecordComponent::getName, RecordComponent::getType)
                    .containsExactlyElementsOf(components);
        });
        assertThat(CancellationOrigin.values())
                .containsExactly(CancellationOrigin.AGENDA, CancellationOrigin.PATIENT_DEACTIVATION);
    }

    /**
     * The deactivation of a patient says that it was the origin, so that nobody writes to them, and never its reason:
     * they may have died (M04-T10).
     */
    @Test
    void aCancellationByADeactivationSaysSoWithoutItsReason() throws SQLException {
        String one = agenda.booked(agenda.booking(TEN));
        String other = agenda.booked(agenda.booking(TEN.plusSeconds(3600)));
        await().atMost(TIMEOUT).until(() -> probe.received().size() == 2 && stored().isEmpty());
        probe.received().clear();
        probe.failing(true);

        agenda.deactivatePatient(agenda.patient);

        await().atMost(TIMEOUT)
                .untilAsserted(() ->
                        assertThat(stored()).extracting(Publication::status).containsExactly("FAILED", "FAILED"));
        assertThat(stored())
                .extracting(publication -> json.readValue(publication.event(), Map.class))
                .containsExactlyInAnyOrder(cancelledByDeactivation(one), cancelledByDeactivation(other));

        probe.failing(false);
        retries.retry();
        await().atMost(TIMEOUT)
                .untilAsserted(() -> assertThat(probe.received())
                        .containsExactlyInAnyOrder(
                                new AppointmentCancelled(
                                        CLINIC_A, UUID.fromString(one), CancellationOrigin.PATIENT_DEACTIVATION),
                                new AppointmentCancelled(
                                        CLINIC_A, UUID.fromString(other), CancellationOrigin.PATIENT_DEACTIVATION)));
    }

    private static Map<String, String> cancelledByDeactivation(String appointment) {
        return Map.of("clinicId", CLINIC_A.toString(), "appointmentId", appointment, "origin", "PATIENT_DEACTIVATION");
    }

    private record Publication(String type, String event, String status, int attempts) {}

    private static int finished() throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner();
                PreparedStatement statement = connection.prepareStatement("SELECT count(*) FROM event_publication"
                        + " WHERE listener_id LIKE '%AppointmentEventsProbe%' AND status = 'COMPLETED'");
                ResultSet count = statement.executeQuery()) {
            count.next();
            return count.getInt(1);
        }
    }

    /** The unfinished ones. */
    private static List<Publication> stored() throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT event_type, serialized_event, status, completion_attempts FROM event_publication"
                                + " WHERE listener_id LIKE '%AppointmentEventsProbe%' AND status <> 'COMPLETED' ORDER BY publication_date");
                ResultSet rows = statement.executeQuery()) {
            List<Publication> found = new ArrayList<>();
            while (rows.next()) {
                found.add(new Publication(rows.getString(1), rows.getString(2), rows.getString(3), rows.getInt(4)));
            }
            return found;
        }
    }
}
