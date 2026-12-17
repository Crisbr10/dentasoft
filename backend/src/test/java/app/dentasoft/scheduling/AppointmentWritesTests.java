package app.dentasoft.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.scheduling.persistence.Appointment;
import app.dentasoft.scheduling.persistence.AppointmentRepository;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.time.Instant;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Only {@code AppointmentWriter} creates, changes or saves an appointment (ADR 0038). The database alone does not refuse
 * an ordinary appointment that overlaps a special case, so one written anywhere else could.
 */
class AppointmentWritesTests {

    private static final String WRITER = "app.dentasoft.scheduling.internal.AppointmentWriter";

    /** What a repository does without writing, by how its methods start. */
    private static final Set<String> READS = Set.of("find", "exists", "count", "get");

    private static final JavaClasses APPLICATION = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("app.dentasoft");

    @Test
    void onlyTheWriterWritesAppointments() {
        assertThat(writers(APPLICATION)).containsExactly(WRITER);
    }

    /** The rule itself, on a class that writes in each way. */
    @Test
    void catchesEveryWayOfWritingOne() {
        JavaClasses fixture =
                new ClassFileImporter().importClasses(Creates.class, Changes.class, Saves.class, Reads.class);

        assertThat(writers(fixture))
                .extracting(name -> name.substring(name.indexOf('$') + 1))
                .containsExactly("Changes", "Creates", "Saves");
    }

    private static Set<String> writers(JavaClasses classes) {
        Set<String> found = new TreeSet<>();
        classes.stream()
                .filter(type -> !type.isEquivalentTo(Appointment.class))
                .flatMap(type -> Stream.concat(
                        type.getCodeUnitCallsFromSelf().stream(), type.getCodeUnitReferencesFromSelf().stream()))
                .filter(AppointmentWritesTests::writes)
                .forEach(call -> found.add(call.getOriginOwner().getName()));
        return found;
    }

    private static boolean writes(JavaAccess<?> call) {
        String name = call.getTarget().getName();
        if (call.getTargetOwner().isEquivalentTo(Appointment.class)) {
            return !name.startsWith("get") && !name.startsWith("is");
        }
        return call.getTargetOwner().isEquivalentTo(AppointmentRepository.class)
                && READS.stream().noneMatch(name::startsWith);
    }

    static class Creates {
        Object create(UUID id, Instant time) {
            return new Appointment(id, id, null, time, time, VisitType.OTHER, null, null);
        }
    }

    static class Changes {
        void change(Appointment appointment) {
            appointment.setStatus(AppointmentStatus.CANCELLED);
        }
    }

    static class Saves {
        void save(AppointmentRepository appointments, Appointment appointment) {
            appointments.save(appointment);
        }
    }

    static class Reads {
        Object read(AppointmentRepository appointments, UUID id) {
            return appointments.findById(id).map(Appointment::getStatus);
        }
    }
}
