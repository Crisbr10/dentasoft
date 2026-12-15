package app.dentasoft.documents;

import java.util.Optional;

/**
 * The active clinic's logo, for every member of the clinic (M05-T06, ADR 0036). Its upload and removal are for the
 * clinic administrator only. The logo is not personal data: reading it is not audited.
 */
public interface ClinicLogos {

    /** The logo in use, if any, and the status of a newer upload not in use yet or refused. */
    ClinicLogoState state();

    /**
     * A signed URL that shows the logo in use, its clean copy, as {@code image/png} until {@code expiresAt}. Not
     * audited, but limited per user like the URLs of documents.
     *
     * @throws org.springframework.web.ErrorResponseException 404 if the clinic has no logo in use, 429 if the user has
     *     asked for too many URLs for now
     */
    DownloadUrl downloadUrl();

    /**
     * The clean copy of the logo in use, a PNG, for {@link PdfRequest#logo()}. Empty if the clinic has no logo, if
     * the newest one is not clean yet, or if the storage cannot give it now: the PDF then goes without logo.
     */
    Optional<byte[]> cleanLogo();
}
