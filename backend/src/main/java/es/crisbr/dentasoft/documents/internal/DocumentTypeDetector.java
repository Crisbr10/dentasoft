package es.crisbr.dentasoft.documents.internal;

import es.crisbr.dentasoft.documents.DocumentMediaType;
import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.mime.MimeTypes;

/**
 * Detects the type of an uploaded document from its content only (M05-T02, ADR 0033): Apache Tika's magic bytes, with
 * no file name and no declared type, which whoever uploads the file chooses. Only the types of {@link
 * DocumentMediaType} are accepted: anything else, SVG included, is empty.
 */
final class DocumentTypeDetector {

    private static final MimeTypes MIME_TYPES = MimeTypes.getDefaultMimeTypes();

    private DocumentTypeDetector() {}

    /**
     * The accepted type of the content, if it is one. Reads only the first bytes of {@code content}, which must
     * support {@code mark} and {@code reset}, and leaves it where it was.
     */
    static Optional<DocumentMediaType> detect(InputStream content) throws IOException {
        if (!content.markSupported()) {
            throw new IllegalArgumentException("The content must support mark and reset");
        }
        String detected =
                MIME_TYPES.detect(content, new Metadata()).getBaseType().toString();
        return DocumentMediaType.ofMimeType(detected);
    }
}
