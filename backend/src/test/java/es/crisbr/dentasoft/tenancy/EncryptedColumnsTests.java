package es.crisbr.dentasoft.tenancy;

import static org.assertj.core.api.Assertions.assertThat;

import es.crisbr.dentasoft.DentasoftApplication;
import es.crisbr.dentasoft.shared.FieldCipher;
import es.crisbr.dentasoft.shared.TestCrypto;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.util.ClassUtils;

/**
 * Guard for the encrypted columns (ADR 0026): the column an {@link EncryptedStringConverter} names is part of what
 * authenticates its values, so it must be the column the converter is mapped to, and no two attributes may share a
 * converter. Otherwise a value could be moved between two columns and still be decrypted.
 *
 * <p>It also fails if the scan finds no encrypted attribute at all, so that it never passes without checking anything.
 */
class EncryptedColumnsTests {

    private static final String BASE_PACKAGE = DentasoftApplication.class.getPackageName();

    @Test
    void everyConverterNamesTheColumnItIsMappedToAndNoneIsShared() {
        assertThat(problems(encryptedAttributes(BASE_PACKAGE))).isEmpty();
    }

    @Test
    void findsTheKnownEncryptedColumns() {
        assertThat(encryptedAttributes(BASE_PACKAGE))
                .extracting(EncryptedAttribute::mappedColumn)
                .contains("patient.national_id", "allergy.substance", "allergy.notes", "medical_history.conditions");
    }

    /** The restore drill checks one value of each encrypted column: it must know them all (restaurar.sh). */
    @Test
    void theRestoreDrillChecksEveryEncryptedColumnOfTheApplication() throws IOException {
        List<String> application = encryptedAttributes(BASE_PACKAGE).stream()
                .filter(attribute -> !isTestClass(attribute.field().getDeclaringClass()))
                .map(EncryptedAttribute::mappedColumn)
                .toList();
        Matcher list = Pattern.compile("(?m)^readonly ENCRYPTED_COLUMNS=\\(([^)]*)\\)$")
                .matcher(Files.readString(repositoryFile(Path.of("infra", "staging", "restaurar.sh"))));

        assertThat(list.find())
                .as("restaurar.sh declares ENCRYPTED_COLUMNS on one line")
                .isTrue();
        assertThat(List.of(list.group(1).trim().split("\\s+")))
                .doesNotHaveDuplicates()
                .containsExactlyInAnyOrderElementsOf(application);
    }

    @Test
    void reportsAConverterMappedToAnotherColumnOrShared() {
        List<EncryptedAttribute> attributes = encryptedAttributesOf(MisusedConverters.class);

        assertThat(problems(attributes))
                .containsExactlyInAnyOrder(
                        "MisusedConverters.other is mapped to misused.other, but its converter"
                                + " EncryptedColumnsTests.NotesConverter encrypts for misused.notes",
                        "EncryptedColumnsTests.NotesConverter is shared by MisusedConverters.notes and"
                                + " MisusedConverters.other: one converter per column");
    }

    @Test
    void failsWhenTheScanFindsNoEncryptedAttribute() {
        assertThat(problems(encryptedAttributes(BASE_PACKAGE + ".nonexistent")))
                .containsExactly("found no attribute with an EncryptedStringConverter under " + BASE_PACKAGE
                        + ": the scan no longer finds the entities, so nothing would be checked");
    }

    private record EncryptedAttribute(Field field, String mappedColumn, EncryptedStringConverter converter) {

        String name() {
            return field.getDeclaringClass().getSimpleName() + "." + field.getName();
        }

        String converterName() {
            return ClassUtils.getShortName(converter.getClass());
        }
    }

    private static List<String> problems(List<EncryptedAttribute> attributes) {
        if (attributes.isEmpty()) {
            return List.of("found no attribute with an EncryptedStringConverter under " + BASE_PACKAGE
                    + ": the scan no longer finds the entities, so nothing would be checked");
        }
        List<String> problems = new ArrayList<>();
        Map<Class<?>, EncryptedAttribute> seen = new HashMap<>();
        for (EncryptedAttribute attribute : attributes) {
            if (!attribute.mappedColumn().equals(attribute.converter().column())) {
                problems.add("%s is mapped to %s, but its converter %s encrypts for %s"
                        .formatted(
                                attribute.name(),
                                attribute.mappedColumn(),
                                attribute.converterName(),
                                attribute.converter().column()));
            }
            EncryptedAttribute other = seen.putIfAbsent(attribute.converter().getClass(), attribute);
            if (other != null) {
                problems.add("%s is shared by %s and %s: one converter per column"
                        .formatted(attribute.converterName(), other.name(), attribute.name()));
            }
        }
        return problems;
    }

    /** The attributes of the application's and the tests' entities that an {@link EncryptedStringConverter} converts. */
    private static List<EncryptedAttribute> encryptedAttributes(String basePackage) {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
        ClassLoader classLoader = EncryptedColumnsTests.class.getClassLoader();
        return scanner.findCandidateComponents(basePackage).stream()
                .map(candidate ->
                        ClassUtils.resolveClassName(Objects.requireNonNull(candidate.getBeanClassName()), classLoader))
                .sorted(Comparator.comparing(Class::getName))
                .flatMap(entity -> encryptedAttributesOf(entity).stream())
                .toList();
    }

    private static List<EncryptedAttribute> encryptedAttributesOf(Class<?> entity) {
        String table = entity.getAnnotation(Table.class).name();
        List<EncryptedAttribute> attributes = new ArrayList<>();
        for (Field field : entity.getDeclaredFields()) {
            Convert convert = field.getAnnotation(Convert.class);
            if (convert != null && EncryptedStringConverter.class.isAssignableFrom(convert.converter())) {
                String column = field.getAnnotation(Column.class).name();
                attributes.add(new EncryptedAttribute(field, table + "." + column, instantiate(convert.converter())));
            }
        }
        return attributes;
    }

    /** Compiled from src/test: the entities of the tests are not part of the application's database. */
    private static boolean isTestClass(Class<?> type) {
        return type.getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toString()
                .contains("test-classes");
    }

    /** From backend/ (Maven) or from the repository root (some IDEs). */
    private static Path repositoryFile(Path relative) {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isRegularFile(dir.resolve(relative))) {
                return dir.resolve(relative);
            }
        }
        throw new IllegalStateException(
                relative + " not found from " + Path.of("").toAbsolutePath());
    }

    /** As Hibernate does through Spring: the constructor that takes the cipher. */
    private static EncryptedStringConverter instantiate(Class<?> converter) {
        try {
            Constructor<?> constructor = converter.getDeclaredConstructor(FieldCipher.class);
            constructor.setAccessible(true);
            return (EncryptedStringConverter) constructor.newInstance(TestCrypto.cipher());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(converter.getName() + " needs a constructor that takes the FieldCipher", e);
        }
    }

    /** Not an entity, so it is in no persistence unit: only its annotations are read, to prove the guard reports misuse. */
    @Table(name = "misused")
    static class MisusedConverters {

        @Convert(converter = NotesConverter.class)
        @Column(name = "notes")
        private String notes;

        @Convert(converter = NotesConverter.class)
        @Column(name = "other")
        private String other;
    }

    static final class NotesConverter extends EncryptedStringConverter {
        NotesConverter(FieldCipher cipher) {
            super(cipher, "misused.notes");
        }
    }
}
