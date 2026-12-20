package app.dentasoft.scheduling;

/**
 * Why a block takes time out of the agenda (V031, M06-T03). A closed list with no free text, so a block never carries
 * personal data.
 */
public enum BlockReason {
    /** Festivo. */
    HOLIDAY,
    /** Vacaciones. */
    VACATION,
    /** Formación. */
    TRAINING,
    /** Otro motivo. */
    OTHER
}
