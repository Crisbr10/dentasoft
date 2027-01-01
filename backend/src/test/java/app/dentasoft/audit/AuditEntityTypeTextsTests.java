package app.dentasoft.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * «Seguridad y auditoría» names every kind of record with a text of {@code es.json}: without it, the screen shows the
 * translation key (#335). The names of the CSV export are in {@code messages.properties}, and {@code AuditLogCsvTests}
 * checks them.
 */
class AuditEntityTypeTextsTests {

    private static final Path TEXTS = Path.of("../frontend/src/assets/i18n/es.json");

    @Test
    void everyEntityTypeHasItsTextOnTheScreen() throws IOException {
        JsonNode texts = JsonMapper.shared().readTree(Files.readString(TEXTS)).at("/auditLog/entityTypes");

        List<String> withoutText = Arrays.stream(AuditEntityType.values())
                .map(AuditEntityType::name)
                .filter(type -> texts.path(type).asString("").isBlank())
                .toList();

        assertThat(withoutText)
                .as("values of AuditEntityType without a text in auditLog.entityTypes of es.json")
                .isEmpty();
    }
}
