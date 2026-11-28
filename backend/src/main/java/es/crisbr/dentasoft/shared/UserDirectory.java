package es.crisbr.dentasoft.shared;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Who the users of the active clinic are, by id: their name and email, which live only in the identity provider
 * (never in the database or the logs). A port, so that a module {@code identity} depends on, such as {@code audit},
 * can show names without depending on {@code identity} back.
 *
 * <p>Only people who belong or belonged to the active clinic, and accepted its invitation, are known: anyone else
 * (another clinic's user, a platform administrator, someone whose invitation is pending) is left out of the answer,
 * so it never tells more than the clinic already knows (ADR 0016).
 *
 * <p>It calls the identity provider, so it must never be called inside a database transaction.
 */
public interface UserDirectory {

    /**
     * The profiles of those of {@code userIds} the active clinic knows; the others are missing from the map.
     *
     * @throws UserDirectoryUnavailableException if the identity provider does not answer
     */
    Map<UUID, UserProfile> profiles(Set<UUID> userIds);

    /**
     * A person as the clinic knows them.
     *
     * @param name first and last name, as the person set them
     */
    record UserProfile(String name, String email) {

        /** Never prints the name or the email, should a profile end up in a log. */
        @Override
        public String toString() {
            return "UserProfile[]";
        }
    }
}
