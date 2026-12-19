package app.dentasoft.documents.internal;

import app.dentasoft.shared.RequestBodyLimit;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/**
 * The upload of documents and of the clinic's logo: their limits, the larger bodies their routes accept and the
 * antivirus (M05-T02, M05-T06, ADR 0033 and 0036).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({
    DocumentsProperties.class,
    ClamavProperties.class,
    LogoProperties.class,
    ErasureRecordProperties.class
})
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

    /** The route of the upload of the clinic's logo (M05-T06). */
    static final String LOGO_PATH = "/api/v1/clinic/logo";

    /** The upload of the clinic's logo accepts a body of its size (2 MB by default). */
    @Bean
    RequestBodyLimit logoUploadBodyLimit(LogoProperties logo) {
        return new RequestBodyLimit(HttpMethod.PUT, LOGO_PATH, logo.maxSize());
    }

    @Bean
    ClamdClient clamdClient(ClamavProperties properties) {
        return new ClamdClient(properties);
    }
}
