package es.crisbr.dentasoft.documents;

/**
 * What a document of a patient is (M05-T02, ADR 0033). A closed list. Clinical documents are seen only by
 * {@code ODONTOLOGO} and {@code HIGIENISTA}, like the medical history; administrative ones by every role of the clinic.
 * There is no category for invoices: they will have their own module.
 */
public enum DocumentCategory {
    /** An X-ray image. Clinical. */
    RADIOGRAPH(true),
    /** A clinical photo (intraoral, extraoral). Clinical. */
    PHOTO(true),
    /** A clinical report, from the clinic or from elsewhere. Clinical. */
    REPORT(true),
    /** Anything else. Clinical, to be safe: nobody knows what it holds. */
    OTHER(true),
    /** A signed consent. Administrative. */
    CONSENT(false),
    /** A quote given to the patient. Administrative. */
    QUOTE(false);

    private final boolean clinical;

    DocumentCategory(boolean clinical) {
        this.clinical = clinical;
    }

    /** Whether only {@code ODONTOLOGO} and {@code HIGIENISTA} see it. */
    public boolean isClinical() {
        return clinical;
    }
}
