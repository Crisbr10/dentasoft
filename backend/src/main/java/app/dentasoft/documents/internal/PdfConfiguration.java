package app.dentasoft.documents.internal;

import app.dentasoft.documents.PdfGenerator;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The PDF generation (M05-T04, ADR 0035): its templates, its limits and its renderer. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PdfProperties.class)
class PdfConfiguration {

    @Bean
    PdfGenerator pdfGenerator(PdfProperties properties) {
        ClassLoader classLoader = PdfConfiguration.class.getClassLoader();
        return new OpenHtmlToPdfGenerator(properties, new PdfTemplates(classLoader), classLoader);
    }
}
