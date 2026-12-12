package app.dentasoft.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.dentasoft.documents.PdfGenerator;
import app.dentasoft.documents.PdfMetadata;
import app.dentasoft.documents.PdfRequest;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.util.unit.DataSize;

/** The PDF generator and its limits ({@code dentasoft.pdf}, M05-T04, ADR 0035). */
class PdfConfigurationTests {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(PdfConfiguration.class);

    @Test
    void bindsTheDefaultLimitsAndGeneratesTheExample() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            PdfProperties properties = context.getBean(PdfProperties.class);
            assertThat(properties.timeout()).isEqualTo(Duration.ofSeconds(30));
            assertThat(properties.maxHtmlSize()).isEqualTo(DataSize.ofMegabytes(2));
            assertThat(properties.maxPages()).isEqualTo(50);
            assertThat(properties.maxOutputSize()).isEqualTo(DataSize.ofMegabytes(10));
            assertThat(properties.threads()).isEqualTo(2);
            assertThat(properties.queueCapacity()).isEqualTo(16);

            byte[] pdf = context.getBean(PdfGenerator.class)
                    .generate(new PdfRequest(
                            "example",
                            Locale.forLanguageTag("es-ES"),
                            Map.of("clinicName", "Clínica Dental Ejemplo", "patientName", "Ana", "amount", "10,00 €"),
                            new PdfMetadata("example.title", "Clínica Dental Ejemplo")));
            assertThat(new String(pdf, 0, 5)).isEqualTo("%PDF-");
        });
    }

    @Test
    void anInvalidLimitStopsTheStart() {
        runner.withPropertyValues("dentasoft.pdf.max-pages=0")
                .run(context -> assertThat(context).hasFailed());
    }
}
