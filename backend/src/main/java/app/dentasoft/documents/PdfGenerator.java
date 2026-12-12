package app.dentasoft.documents;

/**
 * Turns a Thymeleaf template of {@code templates/pdf/} into a PDF/A-2u document (M05-T04, ADR 0035).
 *
 * <p>The template only reaches resources of its own classpath folder, and the clinic's logo, which arrives as bytes:
 * no network, no files, nothing outside {@code templates/pdf/}. Every document embeds its fonts and carries the title
 * and author of its {@link PdfMetadata}, never data of the model. Each generation has a time and a size limit.
 *
 * <p>It does not read the database nor the active clinic: the caller passes every value the template shows.
 */
public interface PdfGenerator {

    /**
     * The PDF of {@code request}.
     *
     * @throws PdfGenerationException if it takes too long, is too large, too many are being generated or it fails
     */
    byte[] generate(PdfRequest request);
}
