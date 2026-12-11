package app.dentasoft.documents;

/**
 * How the browser handles a downloaded document (M05-T03): its {@code Content-Disposition}, signed in the URL. A closed
 * list.
 */
public enum DownloadDisposition {
    /** Saved as a file, under its neutral generated name. */
    ATTACHMENT,
    /**
     * Shown by the browser, for the viewer of M05-T05. Every accepted type is an image or a PDF today; a type the
     * browser cannot show, such as DICOM (M05-T07), must refuse it.
     */
    INLINE
}
