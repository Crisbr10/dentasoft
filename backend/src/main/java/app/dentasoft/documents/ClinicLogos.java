package app.dentasoft.documents;

/**
 * The active clinic's logo, for every member of the clinic (M05-T06, ADR 0036). Its upload and removal are for the
 * clinic administrator only. The logo is not personal data: reading it is not audited.
 */
public interface ClinicLogos {

    /** The logo in use, if any, and the status of a newer upload not in use yet or refused. */
    ClinicLogoState state();
}
