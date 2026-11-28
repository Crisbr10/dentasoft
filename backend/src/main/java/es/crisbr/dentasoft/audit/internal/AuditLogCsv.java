package es.crisbr.dentasoft.audit.internal;

import es.crisbr.dentasoft.audit.AuditActorType;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

/**
 * Writes entries of the audit log as CSV, for the export of Configuración › Seguridad y auditoría (M01-T09). The
 * headers and the names of the codes come from the message files.
 *
 * <ul>
 *   <li>The file leaves the application and may be passed on, so it holds the name and the id of each user, but not
 *       their email. A user whose name is not available, because the clinic does not know them or the identity
 *       provider did not answer, gets a placeholder instead.
 *   <li>UTF-8 with a byte order mark, fields separated by semicolons and lines ended by CRLF, as spreadsheets set to
 *       Spanish open it. Fields are quoted as RFC 4180 says.
 *   <li>A field that a spreadsheet would read as a formula ({@code = + - @}, a tab or a carriage return first) gets an
 *       apostrophe in front, so it stays text (OWASP, CSV injection).
 *   <li>Times are instants in UTC, ISO 8601.
 * </ul>
 */
@Component
public class AuditLogCsv {

    /** The type of the file, for {@code Content-Type}. */
    public static final String MEDIA_TYPE = "text/csv;charset=UTF-8";

    private static final char SEPARATOR = ';';
    private static final String LINE_END = "\r\n";
    private static final byte[] BYTE_ORDER_MARK = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    private static final List<String> HEADERS = List.of(
            "occurredAt",
            "actorType",
            "actorId",
            "actorName",
            "action",
            "entityType",
            "entityId",
            "outcome",
            "requestId");

    private final MessageSource messages;

    AuditLogCsv(MessageSource messages) {
        this.messages = messages;
    }

    public byte[] write(List<AuditLogEntry> entries) {
        Locale locale = LocaleContextHolder.getLocale();
        StringBuilder csv = new StringBuilder();
        line(csv, HEADERS.stream().map(header -> message("audit.csv.header." + header, locale)));
        for (AuditLogEntry entry : entries) {
            line(
                    csv,
                    Stream.of(
                            DateTimeFormatter.ISO_INSTANT.format(entry.occurredAt()),
                            message("audit.actor-type." + entry.actorType().name(), locale),
                            text(entry.actorId()),
                            actorName(entry, locale),
                            message("audit.action." + entry.action().name(), locale),
                            message("audit.entity-type." + entry.entityType().name(), locale),
                            entry.entityId().toString(),
                            message("audit.outcome." + entry.outcome().name(), locale),
                            text(entry.requestId())));
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.writeBytes(BYTE_ORDER_MARK);
        bytes.writeBytes(csv.toString().getBytes(StandardCharsets.UTF_8));
        return bytes.toByteArray();
    }

    private String actorName(AuditLogEntry entry, Locale locale) {
        if (entry.actorType() != AuditActorType.USER) {
            return "";
        }
        return entry.actorName() == null ? message("audit.csv.name-unavailable", locale) : entry.actorName();
    }

    private String message(String code, Locale locale) {
        return messages.getMessage(code, null, locale);
    }

    private static String text(@Nullable UUID id) {
        return id == null ? "" : id.toString();
    }

    private static void line(StringBuilder csv, Stream<String> fields) {
        csv.append(String.join(
                        String.valueOf(SEPARATOR),
                        fields.map(AuditLogCsv::field).toList()))
                .append(LINE_END);
    }

    /**
     * One field, made safe for a spreadsheet and quoted if it needs to be. Leading spaces are looked past: some
     * spreadsheets drop them and still read the formula behind.
     */
    static String field(String value) {
        String start = value.stripLeading();
        boolean formula = !start.isEmpty() && "=+-@".indexOf(start.charAt(0)) >= 0
                || !value.isEmpty() && "\t\r".indexOf(value.charAt(0)) >= 0;
        String safe = formula ? "'" + value : value;
        boolean quoted = safe.indexOf(SEPARATOR) >= 0
                || safe.indexOf('"') >= 0
                || safe.indexOf('\n') >= 0
                || safe.indexOf('\r') >= 0;
        return quoted ? '"' + safe.replace("\"", "\"\"") + '"' : safe;
    }
}
