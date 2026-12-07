package es.crisbr.dentasoft.patients;

import java.util.UUID;

/**
 * Whether the active clinic may write to a patient for a purpose on a channel, for the notifications (M07, ADR 0028).
 * The answer is "no" unless the clinic offers the purpose and the patient's last record for that purpose and channel
 * is a grant: a consent is never presumed (ADR 0031). It reads the database on every call, so a revocation counts as soon as it commits.
 *
 * <p>Called by processes without a user, after they set the clinic (ADR 0013): no role is checked and nothing is
 * written to {@code audit_log}, because the notifications record every message and why it was or was not sent.
 */
public interface ContactConsents {

    /** Whether the patient may be contacted for {@code purpose} on {@code channel}, and why. */
    ContactPermission check(UUID patientId, ContactPurpose purpose, ContactChannel channel);
}
