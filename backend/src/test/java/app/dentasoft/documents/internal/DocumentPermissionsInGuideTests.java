package app.dentasoft.documents.internal;

import static app.dentasoft.GuidePermissions.Kind.DO;
import static app.dentasoft.GuidePermissions.Kind.SEE;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import app.dentasoft.GuidePermissions;
import app.dentasoft.GuidePermissions.Permission;
import app.dentasoft.documents.DocumentCategory;
import app.dentasoft.documents.DocumentDeletionReason;
import app.dentasoft.documents.DocumentMediaType;
import app.dentasoft.documents.DocumentStorage;
import app.dentasoft.documents.DownloadDisposition;
import app.dentasoft.documents.DownloadUrlLifetime;
import app.dentasoft.documents.persistence.Document;
import app.dentasoft.documents.persistence.DocumentRepository;
import app.dentasoft.identity.ClinicRole;
import app.dentasoft.patients.PatientsInUse;
import app.dentasoft.shared.Quotas;
import app.dentasoft.tenancy.ClinicDirectory;
import app.dentasoft.tenancy.TenantContext;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.unit.DataSize;

/**
 * Who sees, downloads and removes each kind of document is decided inside the methods, not in their
 * {@code @PreAuthorize}: it is compared here with «Permisos de cada rol», of the user guide.
 */
class DocumentPermissionsInGuideTests {

    private static final UUID PATIENT = UUID.randomUUID();
    private static final UUID DOCUMENT = UUID.randomUUID();

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final DocumentRecords records = new DocumentRecords(documents, mock(PatientsInUse.class));

    @ParameterizedTest
    @EnumSource(DocumentCategory.class)
    void seesThem(DocumentCategory category) {
        when(documents.findListed(any(), any())).thenAnswer(call -> {
            Collection<DocumentCategory> asked = call.getArgument(1);
            return asked.contains(category) ? List.of(clean(category)) : List.of();
        });

        GuidePermissions.assertSaysTheSame(
                kind("Ver y descargar", category),
                SEE,
                "«DocumentRecords.listOfPatient» con " + category,
                inside(() -> !records.listOfPatient(PATIENT).isEmpty()));
    }

    @ParameterizedTest
    @EnumSource(DocumentCategory.class)
    void downloadsThem(DocumentCategory category) {
        when(documents.findById(any())).thenAnswer(call -> Optional.of(clean(category)));
        Quotas quotas = mock(Quotas.class);
        when(quotas.tryAcquire(anyString(), anyString(), anyInt(), any())).thenReturn(Quotas.Decision.allow());
        StaticMessageSource messages = new StaticMessageSource();
        messages.setUseCodeAsDefaultMessage(true);
        DocumentDownloads downloads = new DocumentDownloads(
                documents,
                mock(PatientsInUse.class),
                mock(DocumentStorage.class),
                quotas,
                new DocumentsProperties(DataSize.ofMegabytes(20), 20, 120),
                mock(ClinicDirectory.class),
                messages);

        GuidePermissions.assertSaysTheSame(
                kind("Ver y descargar", category),
                SEE,
                "«DocumentDownloads.downloadUrl» con " + category,
                inside(() -> {
                    TenantContext.runAs(UUID.randomUUID(), () -> {
                        downloads.downloadUrl(
                                PATIENT, DOCUMENT, DownloadDisposition.INLINE, DownloadUrlLifetime.DEFAULT);
                    });
                    return true;
                }));
    }

    /** What its {@code @PreAuthorize} refuses before, Facturación, never gets here: GuidePermissionsTests. */
    @ParameterizedTest
    @EnumSource(DocumentCategory.class)
    void removesThem(DocumentCategory category) {
        when(documents.findForUpdate(any())).thenAnswer(call -> Optional.of(clean(category)));
        Permission inside = inside(() -> {
            records.deactivate(PATIENT, DOCUMENT, DocumentDeletionReason.ENTERED_IN_ERROR);
            return true;
        });

        GuidePermissions.assertSaysTheSame(
                kind("Quitar", category),
                DO,
                "«DocumentRecords.deactivate» con " + category,
                (roles, own) -> !roles.equals(Set.of(ClinicRole.FACTURACION)) && inside.allows(roles, own));
    }

    private static Permission inside(BooleanSupplier operation) {
        return (roles, own) -> GuidePermissions.as(roles, () -> {
            try {
                return operation.getAsBoolean();
            } catch (DocumentNotFoundException refused) {
                return false;
            }
        });
    }

    private static String kind(String what, DocumentCategory category) {
        return what + (category.isClinical() ? " los clínicos" : " los administrativos");
    }

    private static Document clean(DocumentCategory category) {
        Document document = Document.uploaded(
                PATIENT,
                category,
                UUID.randomUUID(),
                "prueba.pdf",
                DocumentMediaType.PDF,
                10,
                "0".repeat(64),
                Instant.EPOCH);
        document.scannedClean(Instant.EPOCH);
        ReflectionTestUtils.setField(document, "createdAt", Instant.EPOCH);
        return document;
    }
}
