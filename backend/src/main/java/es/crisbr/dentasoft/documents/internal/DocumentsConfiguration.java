package es.crisbr.dentasoft.documents.internal;

import es.crisbr.dentasoft.shared.RequestBodyLimit;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/** The upload of documents: its limits, the larger body its route accepts and the antivirus (M05-T02, ADR 0033). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({DocumentsProperties.class, ClamavProperties.class})
class DocumentsConfiguration {

    /** The route of the upload. */
    static final String UPLOAD_PATH = "/api/v1/clinic/patients/{patientId}/documents";

    /** Only the upload route accepts a body of a document's size; every other route keeps the general limit. */
    @Bean
    RequestBodyLimit documentUploadBodyLimit(DocumentsProperties documents, S3StorageProperties storage) {
        if (documents.maxSize().toBytes() > storage.maxObjectSize().toBytes()) {
            throw new IllegalStateException("dentasoft.documents.max-size (" + documents.maxSize()
                    + ") is larger than dentasoft.s3.max-object-size (" + storage.maxObjectSize() + ")");
        }
        return new RequestBodyLimit(HttpMethod.POST, UPLOAD_PATH, documents.maxSize());
    }

    @Bean
    ClamdClient clamdClient(ClamavProperties properties) {
        return new ClamdClient(properties);
    }
}
