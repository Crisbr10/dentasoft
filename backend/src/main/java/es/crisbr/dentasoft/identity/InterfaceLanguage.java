package es.crisbr.dentasoft.identity;

import com.fasterxml.jackson.annotation.JsonCreator;
import java.util.Locale;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The languages the interface is available in (M02-T10). Only Spanish for now: a new language is a new constant here,
 * in the check of {@code user_account.language} and in the frontend's translations.
 */
public enum InterfaceLanguage {
    ES;

    /** Only the exact name, as {@link AgendaView#fromJson}: never a position. Anything else is a 400. */
    @JsonCreator
    public static InterfaceLanguage fromJson(String name) {
        return valueOf(name);
    }

    /** What the clinic's {@code locale} ({@code es-ES}) gives when the user has not chosen, if it is one of these. */
    public static Optional<InterfaceLanguage> ofLocale(@Nullable String locale) {
        if (locale == null || locale.isBlank()) {
            return Optional.empty();
        }
        String language = Locale.forLanguageTag(locale).getLanguage().toUpperCase(Locale.ROOT);
        for (InterfaceLanguage candidate : values()) {
            if (candidate.name().equals(language)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }
}
