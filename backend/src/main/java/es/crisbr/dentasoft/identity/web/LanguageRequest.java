package es.crisbr.dentasoft.identity.web;

import es.crisbr.dentasoft.identity.InterfaceLanguage;
import org.jspecify.annotations.Nullable;

/**
 * The interface language the user chooses, one of {@link InterfaceLanguage} (any other value is a 400), or {@code
 * null} to follow the active clinic's.
 */
public record LanguageRequest(@Nullable InterfaceLanguage language) {}
