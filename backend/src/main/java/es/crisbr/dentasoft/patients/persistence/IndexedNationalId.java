package es.crisbr.dentasoft.patients.persistence;

/**
 * A national identity document as a patient stores it: the normalized document, which is encrypted, and its blind
 * index in the active clinic. Only {@link NationalIds} creates one, so the two always belong together.
 *
 * <p>Not a record: its constructor is not public, and its {@code toString()} never shows the document.
 */
public final class IndexedNationalId {

    private final String value;
    private final String hash;

    IndexedNationalId(String value, String hash) {
        this.value = value;
        this.hash = hash;
    }

    /** The normalized document. */
    public String value() {
        return value;
    }

    /** Its blind index in the clinic it was made for. */
    public String hash() {
        return hash;
    }

    /** Never the document: this ends up in logs and error messages. */
    @Override
    public String toString() {
        return "IndexedNationalId[***]";
    }
}
