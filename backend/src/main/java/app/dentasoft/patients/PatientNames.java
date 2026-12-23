package app.dentasoft.patients;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What patients of the active clinic are called, for the modules that list data of several (the agenda, M06-T05), and
 * nothing else of them. Authorization and the audit of the read are the caller's.
 */
public interface PatientNames {

    /**
     * The names of those of {@code patientIds} the active clinic has, read in one query. One that is missing from the
     * result is another clinic's, or blocked (ADR 0039).
     */
    Map<UUID, PatientName> of(Collection<UUID> patientIds);

    /**
     * A patient's name. That of a deactivated patient is {@code null} unless the signed-in user is {@code
     * ADMIN_CLINICA}, the only role that sees deactivated patients (ADR 0029).
     */
    record PatientName(@Nullable String givenName, @Nullable String familyName, boolean deactivated) {

        /** A deactivated patient the user may not see. */
        public static final PatientName HIDDEN = new PatientName(null, null, true);

        /** Never prints the name. */
        @Override
        public String toString() {
            return "PatientName[deactivated=" + deactivated + "]";
        }
    }
}
