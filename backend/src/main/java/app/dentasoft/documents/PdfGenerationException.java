package app.dentasoft.documents;

/** A PDF could not be generated (M05-T04, ADR 0035). Its message names the reason, never data of the document. */
public class PdfGenerationException extends RuntimeException {

    /** Why the generation stopped. */
    public enum Reason {
        /** It took longer than {@code dentasoft.pdf.timeout}. */
        TIMEOUT,
        /** The HTML, the pages or the file went past their limits ({@code dentasoft.pdf.*}). */
        TOO_LARGE,
        /** Every renderer is busy: the queue is full, or the document waited its whole time in it. The caller may retry later. */
        BUSY,
        /** The template or the renderer failed. */
        FAILED
    }

    private final Reason reason;

    public PdfGenerationException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public PdfGenerationException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
