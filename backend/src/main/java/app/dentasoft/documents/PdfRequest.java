package app.dentasoft.documents;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * What {@link PdfGenerator} renders (M05-T04, ADR 0035).
 *
 * @param template the name of a template of {@code templates/pdf/}, without {@code .html}: lowercase words joined by
 *     hyphens, optionally in folders ({@code quote}, {@code consents/treatment})
 * @param locale the language of its texts
 * @param variables the values the template shows: {@code th:text} escapes them
 * @param metadata the title and author of the file, which never carry patient data
 * @param logo the clinic's logo as image bytes, or {@code null} without logo: the template shows it with {@code <img
 *     th:if="${clinicLogo}" src="clinic-logo">}. It never arrives as a URL
 */
public record PdfRequest(
        String template, Locale locale, Map<String, Object> variables, PdfMetadata metadata, byte[] logo) {

    /** The variable that says whether the request has a logo; the generator sets it. */
    public static final String LOGO_VARIABLE = "clinicLogo";

    /** The name of a template: also of a fragment it includes ({@code th:insert="~{name :: fragment}"}). */
    public static final Pattern TEMPLATE_NAME =
            Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*(?:/[a-z0-9]+(?:-[a-z0-9]+)*)*");

    public PdfRequest {
        if (template == null || !TEMPLATE_NAME.matcher(template).matches()) {
            throw new IllegalArgumentException("The template must be a name of templates/pdf/ without extension");
        }
        Objects.requireNonNull(locale, "locale");
        Objects.requireNonNull(metadata, "metadata");
        Objects.requireNonNull(variables, "variables");
        if (variables.containsKey(LOGO_VARIABLE)) {
            throw new IllegalArgumentException(LOGO_VARIABLE + " is set by the generator");
        }
        variables = Collections.unmodifiableMap(new LinkedHashMap<>(variables));
        if (logo != null && logo.length == 0) {
            throw new IllegalArgumentException("An empty logo is no logo: pass null");
        }
        logo = logo == null ? null : logo.clone();
    }

    /** A request without logo. */
    public PdfRequest(String template, Locale locale, Map<String, Object> variables, PdfMetadata metadata) {
        this(template, locale, variables, metadata, null);
    }

    /** A copy of the logo, or {@code null} without logo. */
    @Override
    public byte[] logo() {
        return logo == null ? null : logo.clone();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PdfRequest that
                && template.equals(that.template)
                && locale.equals(that.locale)
                && variables.equals(that.variables)
                && metadata.equals(that.metadata)
                && Arrays.equals(logo, that.logo);
    }

    @Override
    public int hashCode() {
        return Objects.hash(template, locale, variables, metadata, Arrays.hashCode(logo));
    }

    /** Without the values of the variables nor the logo, which may hold patient data. */
    @Override
    public String toString() {
        return "PdfRequest[template=" + template + ", locale=" + locale + ", variables=" + variables.keySet()
                + ", logo=" + (logo != null) + "]";
    }
}
