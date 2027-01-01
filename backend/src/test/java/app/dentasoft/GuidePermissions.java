package app.dentasoft;

import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.identity.ClinicRole;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * The tables of «Permisos de cada rol» in the user guide, and how a permission of the backend is compared with one of
 * their rows. {@link GuidePermissionsTests} does it for every {@code @PreAuthorize}; the rules written inside a method
 * have their own cases, in the package of each service.
 *
 * <p>The messages of a failure are in Spanish, like the page they point to and the other checks of the guide.
 */
public final class GuidePermissions {

    private static final String PAGE = "docs/guia/permisos-de-cada-rol.md";

    private static final List<String> HEADER =
            List.of("Qué", "Administración", "Odontología", "Higiene dental", "Recepción", "Facturación");

    private static final List<Row> ROWS = read();

    private GuidePermissions() {}

    /** What the page answers for a role. {@link #SEE_ONLY} is a row whose permissions are of both {@link Kind}s. */
    public enum Answer {
        YES("Sí"),
        SEE_ONLY("Solo ver"),
        OWN("Solo lo suyo"),
        TWO_ROLES("Con dos roles"),
        NO("No");

        private final String text;

        Answer(String text) {
            this.text = text;
        }

        static Answer of(String text) {
            return Arrays.stream(values())
                    .filter(answer -> answer.text.equals(text))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("«" + text + "» no es una respuesta de la tabla"));
        }
    }

    /** Whether a permission is to see what its row says, or to do it. */
    public enum Kind {
        SEE,
        DO
    }

    /** Whether someone with exactly these roles in the clinic may do it, with what is theirs or with another's. */
    @FunctionalInterface
    public interface Permission {
        boolean allows(Set<ClinicRole> roles, boolean own);
    }

    record Row(int line, String table, String title, Map<ClinicRole, Answer> answers) {}

    static List<Row> rows() {
        return ROWS;
    }

    static Row row(String title) {
        return ROWS.stream()
                .filter(row -> row.title().equals(title))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "Ninguna tabla de " + PAGE + " tiene la fila «" + title + "», que este test compara."));
    }

    /** Fails if the page does not say about {@code permission} what the backend does, for every role. */
    public static void assertSaysTheSame(String title, Kind kind, String name, Permission permission) {
        assertThat(differences(row(title), kind, name, permission)).isEmpty();
    }

    /** One text per role whose answer is another: the permission, the row and the page. */
    static List<String> differences(Row row, Kind kind, String name, Permission permission) {
        List<String> differences = new ArrayList<>();
        for (ClinicRole role : ClinicRole.values()) {
            Answer written = row.answers().get(role);
            Answer actual = answer(role, permission);
            if (actual != expected(written, kind)) {
                differences.add("""

                        Ha cambiado el permiso %s.
                          %s: el backend dice «%s» y la guía dice «%s».
                          Fila «%s», de la tabla «%s».
                          Página %s, línea %d.
                          Si el cambio es a propósito, corrige esa celda. Si no, corrige el permiso.
                        """.formatted(
                                name,
                                HEADER.get(role.ordinal() + 1),
                                actual.text,
                                written.text,
                                row.title(),
                                row.table(),
                                PAGE,
                                row.line()));
            }
        }
        return differences;
    }

    private static Answer expected(Answer written, Kind kind) {
        if (written != Answer.SEE_ONLY) {
            return written;
        }
        return kind == Kind.SEE ? Answer.YES : Answer.NO;
    }

    private static Answer answer(ClinicRole role, Permission permission) {
        if (permission.allows(Set.of(role), false)) {
            return Answer.YES;
        }
        if (permission.allows(Set.of(role), true)) {
            return Answer.OWN;
        }
        boolean withAnother = Arrays.stream(ClinicRole.values())
                .filter(other -> other != role && !permission.allows(Set.of(other), true))
                .anyMatch(other -> permission.allows(Set.of(role, other), true));
        return withAnother ? Answer.TWO_ROLES : Answer.NO;
    }

    /** What {@code operation} returns to someone with these roles in the clinic, for a rule inside a method. */
    public static boolean as(Set<ClinicRole> roles, BooleanSupplier operation) {
        boolean[] result = new boolean[1];
        TestSecurityContext.runAs(
                UUID.randomUUID(),
                roles.stream().map(ClinicRole::name).toList(),
                () -> result[0] = operation.getAsBoolean());
        return result[0];
    }

    /** The whole page. */
    static String text() {
        try {
            return Files.readString(Path.of("..").resolve(PAGE));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<Row> read() {
        List<String> lines = text().lines().toList();
        List<Row> rows = new ArrayList<>();
        String section = "";
        boolean inTable = false;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.startsWith("## ")) {
                section = line.substring(3).strip();
            }
            if (!line.startsWith("|")) {
                inTable = false;
                continue;
            }
            List<String> cells = cells(line);
            if (cells.equals(HEADER)) {
                inTable = true;
                // The row of dashes under the header.
                i++;
            } else if (inTable) {
                rows.add(row(i + 1, section, cells));
            }
        }
        return List.copyOf(rows);
    }

    private static Row row(int line, String section, List<String> cells) {
        if (cells.size() != HEADER.size()) {
            throw new IllegalStateException(PAGE + ":" + line + ": la fila no tiene " + HEADER.size() + " celdas");
        }
        Map<ClinicRole, Answer> answers = new EnumMap<>(ClinicRole.class);
        for (ClinicRole role : ClinicRole.values()) {
            answers.put(role, Answer.of(cells.get(role.ordinal() + 1)));
        }
        return new Row(line, section, cells.getFirst(), answers);
    }

    private static List<String> cells(String line) {
        String inside = line.strip().replaceAll("^\\||\\|$", "");
        return Arrays.stream(inside.split("\\|")).map(String::strip).toList();
    }
}
