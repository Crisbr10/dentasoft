package app.dentasoft.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The rules of the PDF templates (M05-T04, ADR 0035): values only escaped, and templates only from the classpath.
 *
 * <ul>
 *   <li>No template of {@code templates/pdf/} writes a value without escaping it: no {@code th:utext} (nor {@code
 *       data-th-utext}), no unescaped inlining {@code [( … )]}, and no preprocessing {@code __ … __}, which would
 *       evaluate a value as an expression.
 *   <li>The only template resolver is the classpath one of {@link PdfTemplates}: no code builds a template from text
 *       ({@code StringTemplateResolver}…) nor creates another Thymeleaf engine.
 * </ul>
 */
class PdfTemplateRulesTests {

    private static final Path TEMPLATES = Path.of("src/main/resources/templates/pdf");
    private static final Path MAIN_CODE = Path.of("src/main/java");
    private static final Path PDF_TEMPLATES_CLASS =
            MAIN_CODE.resolve("app/dentasoft/documents/internal/PdfTemplates.java");

    /** A value written without escaping, or evaluated as an expression. */
    private static final Pattern UNESCAPED =
            Pattern.compile("th:utext|data-th-utext|\\[\\(|__", Pattern.CASE_INSENSITIVE);

    /** Resolvers and resources that make a template of text, a URL or a file. */
    private static final Pattern OTHER_RESOLVERS =
            Pattern.compile("StringTemplateResolver|UrlTemplateResolver|FileTemplateResolver|DefaultTemplateResolver"
                    + "|WebApplicationTemplateResolver|StringTemplateResource|UrlTemplateResource"
                    + "|FileTemplateResource|SpringResourceTemplateResolver");

    /** Creating or configuring a Thymeleaf engine: only {@link PdfTemplates} does it. */
    private static final Pattern ENGINE_SETUP = Pattern.compile(
            "new\\s+(?:TemplateEngine|SpringTemplateEngine)\\s*\\(|\\.(?:set|add)TemplateResolvers?\\s*\\(");

    @Test
    void theTemplatesNeverWriteAValueWithoutEscapingIt() throws IOException {
        List<String> violations = new ArrayList<>();
        try (Stream<Path> files = Files.walk(TEMPLATES)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String content = Files.readString(file, StandardCharsets.UTF_8);
                if (UNESCAPED.matcher(content).find()) {
                    violations.add(TEMPLATES.relativize(file).toString());
                }
            }
        }

        assertThat(violations).as("PDF templates that write values unescaped").isEmpty();
        assertThat(TEMPLATES.resolve("example.html")).exists();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "<p th:utext=\"${name}\"></p>",
                "<p data-th-utext=\"${name}\"></p>",
                "<p TH:UTEXT=\"${name}\"></p>",
                "<p th:uText=\"${name}\"></p>",
                "<p>[(${name})]</p>",
                "<p th:text=\"${__${field}__}\"></p>"
            })
    void theRuleCatchesEveryUnescapedForm(String template) {
        assertThat(UNESCAPED.matcher(template).find()).isTrue();
    }

    @Test
    void theRuleAcceptsEscapedValues() {
        assertThat(UNESCAPED.matcher("<p th:text=\"${name}\">[[${name}]]</p>").find())
                .isFalse();
    }

    @Test
    void noCodeBuildsATemplateFromTextNorAnotherEngine() throws IOException {
        List<String> otherResolvers = new ArrayList<>();
        List<String> otherEngines = new ArrayList<>();
        try (Stream<Path> files = Files.walk(MAIN_CODE)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                String content = Files.readString(file, StandardCharsets.UTF_8);
                if (OTHER_RESOLVERS.matcher(content).find()) {
                    otherResolvers.add(MAIN_CODE.relativize(file).toString());
                }
                if (ENGINE_SETUP.matcher(content).find() && !file.equals(PDF_TEMPLATES_CLASS)) {
                    otherEngines.add(MAIN_CODE.relativize(file).toString());
                }
            }
        }

        assertThat(otherResolvers)
                .as("code with a template resolver of text, URL or file")
                .isEmpty();
        assertThat(otherEngines)
                .as("code that sets up a Thymeleaf engine outside PdfTemplates")
                .isEmpty();
        assertThat(ENGINE_SETUP.matcher(Files.readString(PDF_TEMPLATES_CLASS)).find())
                .isTrue();
    }

    @Test
    void theEngineHasOnlyTheClasspathResolver() {
        PdfTemplates templates = new PdfTemplates(getClass().getClassLoader());

        assertThat(templates.engine().getTemplateResolvers())
                .singleElement()
                .isInstanceOf(PdfTemplates.NamedTemplateResolver.class);
    }
}
