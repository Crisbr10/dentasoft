package app.dentasoft.documents.internal;

import app.dentasoft.documents.PdfRequest;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import org.springframework.context.MessageSource;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.thymeleaf.IEngineConfiguration;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;
import org.thymeleaf.context.ITemplateContext;
import org.thymeleaf.messageresolver.IMessageResolver;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;
import org.thymeleaf.templateresource.ITemplateResource;

/**
 * The Thymeleaf of the PDFs (M05-T04, ADR 0035): templates only from the classpath folder {@value
 * PdfResources#TEMPLATE_FOLDER}, in HTML mode, with their texts from {@code pdf/messages.properties}.
 *
 * <p>There is no other template resolver: never one of strings, URLs or files, nor a template built from text, so
 * no data can become a template ({@code PdfTemplateRulesTests}). A template name, also of a fragment ({@code
 * th:insert="~{name :: fragment}"}), is lowercase words joined by hyphens, optionally in folders: never {@code ..}.
 */
final class PdfTemplates {

    /** The bundle of the texts of the PDFs. */
    static final String MESSAGES = "pdf/messages";

    private final TemplateEngine engine;
    private final MessageSource messages;

    PdfTemplates(ClassLoader classLoader) {
        ResourceBundleMessageSource bundle = new ResourceBundleMessageSource();
        bundle.setBasename(MESSAGES);
        bundle.setBundleClassLoader(classLoader);
        bundle.setDefaultEncoding(StandardCharsets.UTF_8.name());
        bundle.setFallbackToSystemLocale(false);
        this.messages = bundle;

        engine = new TemplateEngine();
        engine.setTemplateResolver(new NamedTemplateResolver(classLoader));
        engine.setMessageResolver(new PdfMessageResolver(bundle));
    }

    /** The HTML of {@code template} with {@code variables}, in {@code locale}. */
    String render(String template, Locale locale, Map<String, Object> variables) {
        return engine.process(template, new Context(locale, variables));
    }

    /** The text of {@code key} in {@code locale}: a missing key fails, so a PDF never shows a key. */
    String message(String key, Locale locale) {
        return messages.getMessage(key, null, locale);
    }

    /** The engine, for the tests that check its configuration. */
    TemplateEngine engine() {
        return engine;
    }

    /** Classpath templates whose names never leave the folder. */
    static final class NamedTemplateResolver extends ClassLoaderTemplateResolver {

        NamedTemplateResolver(ClassLoader classLoader) {
            super(classLoader);
            setPrefix(PdfResources.TEMPLATE_FOLDER);
            setSuffix(".html");
            setTemplateMode(TemplateMode.HTML);
            setCharacterEncoding(StandardCharsets.UTF_8.name());
            setCheckExistence(true);
            setCacheable(true);
        }

        @Override
        protected ITemplateResource computeTemplateResource(
                IEngineConfiguration configuration,
                String ownerTemplate,
                String template,
                String resourceName,
                String characterEncoding,
                Map<String, Object> templateResolutionAttributes) {
            if (template == null || !PdfRequest.TEMPLATE_NAME.matcher(template).matches()) {
                throw new IllegalArgumentException("Not a PDF template name");
            }
            return super.computeTemplateResource(
                    configuration,
                    ownerTemplate,
                    template,
                    resourceName,
                    characterEncoding,
                    templateResolutionAttributes);
        }
    }

    /** {@code #{key}} from the PDF messages; a missing key fails instead of printing {@code ??key??}. */
    private record PdfMessageResolver(MessageSource messages) implements IMessageResolver {

        @Override
        public String getName() {
            return "pdf-messages";
        }

        @Override
        public Integer getOrder() {
            return 0;
        }

        @Override
        public String resolveMessage(ITemplateContext context, Class<?> origin, String key, Object[] parameters) {
            return messages.getMessage(key, parameters, null, context.getLocale());
        }

        @Override
        public String createAbsentMessageRepresentation(
                ITemplateContext context, Class<?> origin, String key, Object[] parameters) {
            throw new IllegalStateException("Missing PDF message " + key);
        }
    }
}
