package app.dentasoft.documents.internal;

import app.dentasoft.shared.Logging;
import com.openhtmltopdf.util.Diagnostic;
import com.openhtmltopdf.util.XRLogger;
import java.util.logging.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The log of OpenHTMLtoPDF without its messages (M05-T04, ADR 0035): they quote the text being laid out, such as a
 * character without glyph, and the URIs of the template. Only the identifier of each message is logged, so a warning
 * can still be found in its source.
 */
final class RedactedRendererLogger implements XRLogger {

    private static final Logger log = LoggerFactory.getLogger("app.dentasoft.documents.pdf.renderer");

    @Override
    public void log(Diagnostic diagnostic) {
        String id = diagnostic.getLogMessageId().getEnum().name();
        if (isWarning(diagnostic.getLevel())) {
            if (diagnostic.hasError()) {
                log.warn("PDF renderer: {}", id, Logging.redacted(diagnostic.getError()));
            } else {
                log.warn("PDF renderer: {}", id);
            }
        } else {
            log.debug("PDF renderer: {}", id);
        }
    }

    /** Only through {@link #log(Diagnostic)}; the message is dropped. */
    @Override
    public void log(String where, Level level, String message) {
        log.debug("PDF renderer message from {}", where);
    }

    /** Only through {@link #log(Diagnostic)}; the message is dropped. */
    @Override
    public void log(String where, Level level, String message, Throwable error) {
        log.debug("PDF renderer message from {}", where, Logging.redacted(error));
    }

    @Override
    public void setLevel(String logger, Level level) {
        // The level is the one of the application's log.
    }

    @Override
    public boolean isLogLevelEnabled(Diagnostic diagnostic) {
        return isWarning(diagnostic.getLevel()) ? log.isWarnEnabled() : log.isDebugEnabled();
    }

    private static boolean isWarning(Level level) {
        return level.intValue() >= Level.WARNING.intValue();
    }
}
