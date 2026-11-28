package es.crisbr.dentasoft.audit.internal;

import static org.assertj.core.api.Assertions.assertThat;

import es.crisbr.dentasoft.audit.AuditAction;
import es.crisbr.dentasoft.audit.AuditActorType;
import es.crisbr.dentasoft.audit.AuditEntityType;
import es.crisbr.dentasoft.audit.AuditOutcome;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.support.ResourceBundleMessageSource;

/**
 * The CSV of the audit log export (M01-T09): what each column holds, the placeholders, and fields a spreadsheet can
 * never take for a formula. The messages are the application's own.
 */
class AuditLogCsvTests {

    private static final UUID USER = UUID.fromString("0192f0a0-0000-7000-8000-0000000000c1");
    private static final UUID ENTITY = UUID.fromString("0192f0a0-0000-7000-8000-0000000000c2");
    private static final UUID REQUEST = UUID.fromString("0192f0a0-0000-7000-8000-0000000000c3");
    private static final Instant WHEN = Instant.parse("2026-11-28T10:15:30.123456Z");

    private final AuditLogCsv csv = new AuditLogCsv(messages());

    @Test
    void holdsAHeaderAndOneLinePerEntryWithTheNameAndIdButNoEmail() {
        String file = text(csv.write(
                List.of(entry(AuditActorType.USER, USER, "Ana Pruebas", "ana@clinica-a.test", AuditOutcome.SUCCESS))));

        assertThat(file)
                .isEqualTo("Fecha (UTC);Tipo de actor;Id del usuario;Usuario;Acción;Entidad;Id de la entidad;"
                        + "Resultado;Id de la petición\r\n"
                        + "2026-11-28T10:15:30.123456Z;Usuario;" + USER + ";Ana Pruebas;Modificación;Gabinete;"
                        + ENTITY + ";Correcto;" + REQUEST + "\r\n")
                .doesNotContain("ana@clinica-a.test");
    }

    @Test
    void startsWithAByteOrderMarkSoSpreadsheetsReadItAsUtf8() {
        byte[] file = csv.write(List.of());

        assertThat(Arrays.copyOf(file, 3)).containsExactly(0xEF, 0xBB, 0xBF);
    }

    /** S8, S9: a user whose name is not available goes by id with a placeholder; the system and platform by type. */
    @Test
    void aMissingNameGetsAPlaceholderAndTheSystemNone() {
        String file = text(csv.write(List.of(
                entry(AuditActorType.USER, USER, null, null, AuditOutcome.DENIED),
                entry(AuditActorType.SYSTEM, null, null, null, AuditOutcome.SUCCESS),
                entry(AuditActorType.PLATFORM, null, null, null, AuditOutcome.SUCCESS))));

        List<String> lines = file.lines().toList();
        assertThat(lines.get(1))
                .contains(";Usuario;" + USER + ";nombre no disponible;")
                .contains(";Denegado;");
        assertThat(lines.get(2)).contains(";Sistema;;;");
        assertThat(lines.get(3)).contains(";Plataforma;;;");
    }

    /** A name is free text: a person may call themselves "=HYPERLINK(…)". */
    @Test
    void aNameThatLooksLikeAFormulaStaysText() {
        String file = text(csv.write(List.of(entry(
                AuditActorType.USER, USER, "=HYPERLINK(\"https://x.test\";\"Ana\")", null, AuditOutcome.SUCCESS))));

        assertThat(file).contains(";\"'=HYPERLINK(\"\"https://x.test\"\";\"\"Ana\"\")\";");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "Ana Pruebas|Ana Pruebas",
                "=1+1|'=1+1",
                "+34 600|'+34 600",
                "-1|'-1",
                "@SUM(A1)|'@SUM(A1)",
                "`  =1+1`|`'  =1+1`",
                "Ana -1|Ana -1",
                "a;b|`\"a;b\"`",
                "di \"hola\"|`\"di \"\"hola\"\"\"`",
                "``|``"
            })
    void fieldsAreMadeSafeAndQuotedWhenNeeded(String value, String field) {
        assertThat(AuditLogCsv.field(value)).isEqualTo(field);
    }

    @Test
    void tabsAndLineBreaksAreKeptInsideTheField() {
        assertThat(AuditLogCsv.field("\tAna")).isEqualTo("'\tAna");
        assertThat(AuditLogCsv.field("\rAna")).isEqualTo("\"'\rAna\"");
        assertThat(AuditLogCsv.field("Ana\nPruebas")).isEqualTo("\"Ana\nPruebas\"");
    }

    /** A module that adds an entity type, action or outcome must name it in the message files too. */
    @Test
    void everyCodeHasAName() {
        ResourceBundleMessageSource messages = messages();
        for (AuditEntityType type : AuditEntityType.values()) {
            for (AuditAction action : AuditAction.values()) {
                for (AuditOutcome outcome : AuditOutcome.values()) {
                    for (AuditActorType actor : AuditActorType.values()) {
                        AuditLogEntry entry = new AuditLogEntry(
                                UUID.randomUUID(), WHEN, actor, null, null, null, action, type, ENTITY, outcome, null);
                        assertThat(text(new AuditLogCsv(messages).write(List.of(entry))))
                                .hasLineCount(2);
                    }
                }
            }
        }
    }

    private static AuditLogEntry entry(
            AuditActorType actorType,
            @Nullable UUID actorId,
            @Nullable String name,
            @Nullable String email,
            AuditOutcome outcome) {
        return new AuditLogEntry(
                UUID.randomUUID(),
                WHEN,
                actorType,
                actorId,
                name,
                email,
                AuditAction.UPDATE,
                AuditEntityType.LOCATION,
                ENTITY,
                outcome,
                REQUEST);
    }

    private static String text(byte[] file) {
        return new String(file, 3, file.length - 3, StandardCharsets.UTF_8);
    }

    private static ResourceBundleMessageSource messages() {
        ResourceBundleMessageSource messages = new ResourceBundleMessageSource();
        messages.setBasename("messages");
        messages.setDefaultEncoding(StandardCharsets.UTF_8.name());
        messages.setFallbackToSystemLocale(false);
        messages.setUseCodeAsDefaultMessage(false);
        return messages;
    }
}
