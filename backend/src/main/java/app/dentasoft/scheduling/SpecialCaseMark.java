package app.dentasoft.scheduling;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * Why an appointment is a special case, for whoever opens it in the agenda (M06-T05).
 *
 * @param markedByName the name of who marked it, or {@code null} if the clinic does not know them or the identity
 *     provider did not answer
 */
public record SpecialCaseMark(String reason, @Nullable String markedByName, Instant markedAt) {

    /** Never prints the reason nor the name. */
    @Override
    public String toString() {
        return "SpecialCaseMark[markedAt=" + markedAt + "]";
    }
}
