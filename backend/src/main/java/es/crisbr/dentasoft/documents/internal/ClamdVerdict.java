package es.crisbr.dentasoft.documents.internal;

/** What {@code clamd} said about a content. */
sealed interface ClamdVerdict {

    /** {@code OK}: nothing found. */
    record Clean() implements ClamdVerdict {}

    /**
     * {@code FOUND}: a signature matched. {@code Heuristics.Encrypted.*} and {@code Heuristics.Limits.Exceeded.*} say
     * that it could not be checked, not that something was found.
     *
     * @param signature its name, only letters, digits and {@code ._:/+-}; never data of the patient
     */
    record Found(String signature) implements ClamdVerdict {

        /** Whether it means "could not be checked" rather than "something was found". */
        boolean notChecked() {
            return signature.startsWith("Heuristics.Encrypted.") || signature.startsWith("Heuristics.Limits.Exceeded");
        }
    }

    /** The content is larger than {@code clamd} accepts ({@code StreamMaxLength}). */
    record TooLarge() implements ClamdVerdict {}
}
