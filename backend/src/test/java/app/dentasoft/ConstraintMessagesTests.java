package app.dentasoft;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Constraint;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;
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
 * after a package is renamed.
 */
class ConstraintMessagesTests {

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
            messages.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return messages;
    }
}
