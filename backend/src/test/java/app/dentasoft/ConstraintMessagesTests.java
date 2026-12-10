package app.dentasoft;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Constraint;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.util.ClassUtils;

/**
 * Every Bean Validation constraint of the application reads its default message from {@code messages.properties},
 * under a key named after the constraint's package (such as {@code {app.dentasoft.shared.KnownTimeZone.message}}). A
 * key that does not resolve is not an error for Hibernate Validator: the client would get the raw {@code {key}}
 * instead of the Spanish text. This fails if a constraint points to a key that the file does not have, for example
 * after a package is renamed. The same holds for the keys named in a {@code message} attribute, such as
 * {@code @AssertTrue(message = "{app.dentasoft.identity.PractitionerLicense.required}")}.
 */
class ConstraintMessagesTests {

    /** A message key named after a package of the application, as written in the sources: {@code {app.dentasoft.…}}. */
    private static final Pattern MESSAGE_KEY = Pattern.compile("\\{(app\\.dentasoft\\.[A-Za-z0-9_.]+)}");

    @Test
    void everyConstraintMessageKeyIsInMessagesProperties() throws Exception {
        Properties messages = messages();
        List<Class<?>> constraints = constraints();

        assertThat(constraints).isNotEmpty();
        assertThat(constraints).allSatisfy(constraint -> {
            String message = (String) constraint.getMethod("message").getDefaultValue();
            assertThat(message).as(constraint.getName()).startsWith("{").endsWith("}");
            String key = message.substring(1, message.length() - 1);
            assertThat(key).as(constraint.getName()).startsWith("app.dentasoft.");
            assertThat(messages).as(constraint.getName()).containsKey(key);
        });
    }

    @Test
    void everyMessageKeyNamedInTheSourcesIsInMessagesProperties() throws Exception {
        Properties messages = messages();
        List<String> keys = sourceMessageKeys(Path.of("src/main/java"));

        assertThat(keys).isNotEmpty();
        assertThat(keys).allSatisfy(key -> assertThat(messages).as(key).containsKey(key));
    }

    private static List<String> sourceMessageKeys(Path root) throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(file -> file.toString().endsWith(".java"))
                    .flatMap(ConstraintMessagesTests::messageKeysIn)
                    .distinct()
                    .toList();
        }
    }

    private static Stream<String> messageKeysIn(Path file) {
        try {
            return MESSAGE_KEY.matcher(Files.readString(file)).results().map(match -> match.group(1));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<Class<?>> constraints() {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition definition) {
                return definition.getMetadata().isAnnotation();
            }
        };
        scanner.addIncludeFilter(new AnnotationTypeFilter(Constraint.class));
        return scanner.findCandidateComponents("app.dentasoft").stream()
                .map(BeanDefinition::getBeanClassName)
                .<Class<?>>map(name -> ClassUtils.resolveClassName(name, null))
                .toList();
    }

    private static Properties messages() throws IOException {
        Properties messages = new Properties();
        try (InputStream in = ConstraintMessagesTests.class.getResourceAsStream("/messages.properties")) {
            assertThat(in).as("messages.properties on the classpath").isNotNull();
            messages.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return messages;
    }
}
