package es.crisbr.dentasoft.documents;

import java.util.Arrays;
import java.util.Optional;

/**
 * The closed list of types a document can have (M05-T02, ADR 0033), always detected from the content. SVG is never
 * accepted: it is XML and can hold code. DICOM is M05-T07.
 */
public enum DocumentMediaType {
    JPEG("image/jpeg", "jpg"),
    PNG("image/png", "png"),
    PDF("application/pdf", "pdf");

    private final String mimeType;
    private final String extension;

    DocumentMediaType(String mimeType, String extension) {
        this.mimeType = mimeType;
        this.extension = extension;
    }

    /** The media type, as served and stored ({@code document.media_type}). */
    public String mimeType() {
        return mimeType;
    }

    /** The file extension for a generated download name, without the dot. */
    public String extension() {
        return extension;
    }

    /** The accepted type with this media type, if it is one. */
    public static Optional<DocumentMediaType> ofMimeType(String mimeType) {
        return Arrays.stream(values())
                .filter(type -> type.mimeType.equals(mimeType))
                .findFirst();
    }
}
