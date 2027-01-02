package app.dentasoft.tenancy;

/**
 * Whether the active clinic has one step of its setup done (M00-T29). Each module contributes the checks of its own data
 * as Spring beans, so tenancy depends on none of them; there is exactly one for each {@link SetupStep}.
 *
 * <p>{@link #done} runs in a read-only transaction of its own: after an error PostgreSQL refuses every other query of the
 * same transaction, and one step that cannot be checked must not take the others with it. It only asks whether
 * something exists: no list of people or records is read, and nothing it does goes to the audit log.
 */
public interface SetupCheck {

    /** Only {@code ADMIN_CLINICA} sets up the clinic. */
    String ADMIN = "hasRole('ADMIN_CLINICA')";

    SetupStep step();

    boolean done();
}
