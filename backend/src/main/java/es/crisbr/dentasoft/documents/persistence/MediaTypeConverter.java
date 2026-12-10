package es.crisbr.dentasoft.documents.persistence;

import es.crisbr.dentasoft.documents.DocumentMediaType;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.jspecify.annotations.Nullable;

/** Stores a {@link DocumentMediaType} as its media type ({@code document.media_type}), as V025 checks it. */
@Converter
class MediaTypeConverter implements AttributeConverter<DocumentMediaType, String> {

    @Override
    public @Nullable String convertToDatabaseColumn(@Nullable DocumentMediaType type) {
        return type == null ? null : type.mimeType();
    }

    @Override
    public @Nullable DocumentMediaType convertToEntityAttribute(@Nullable String mimeType) {
        return mimeType == null
                ? null
                : DocumentMediaType.ofMimeType(mimeType)
                        .orElseThrow(() -> new IllegalStateException("Unknown document media type in the database"));
    }
}
