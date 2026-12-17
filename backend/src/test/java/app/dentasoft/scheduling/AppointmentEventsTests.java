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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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
    private JsonMapper json;

    private AgendaFixture agenda;

    @BeforeEach
    void seed() throws SQLException {
        agenda = new AgendaFixture(mvc, context);
        agenda.seed();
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
    void everyChangeThatOthersNeedHasItsEvent() {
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
                        new AppointmentCancelled(CLINIC_A, UUID.fromString(cancelled)));
        // Nothing accumulates: each publication is deleted when its listener finishes.
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(stored()).isEmpty());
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

    /** The table has no clinic nor isolation: no appointment event may ever carry anything but identifiers. */
    @Test
    void everyAppointmentEventIsMadeOfIdentifiers() {
        assertThat(AppointmentEvent.class.getPermittedSubclasses())
                .hasSize(4)
                .allSatisfy(event -> assertThat(event.getRecordComponents())
                        .extracting(RecordComponent::getName, RecordComponent::getType)
                        .containsExactly(tuple("clinicId", UUID.class), tuple("appointmentId", UUID.class)));
    }

    private record Publication(String type, String event, String status) {}

    private static List<Publication> stored() throws SQLException {
        try (Connection connection = TestPostgresConfiguration.connectAsOwner();
                PreparedStatement statement =
                        connection.prepareStatement("SELECT event_type, serialized_event, status FROM event_publication"
                                + " WHERE listener_id LIKE '%AppointmentEventsProbe%' ORDER BY publication_date");
                ResultSet rows = statement.executeQuery()) {
            List<Publication> found = new ArrayList<>();
            while (rows.next()) {
                found.add(new Publication(rows.getString(1), rows.getString(2), rows.getString(3)));
            }
            return found;
        }
    }
}
