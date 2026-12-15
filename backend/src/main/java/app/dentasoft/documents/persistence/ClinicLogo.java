package app.dentasoft.documents.persistence;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedEntity;
import app.dentasoft.documents.ClinicLogoStatus;
import app.dentasoft.documents.DocumentMediaType;
import app.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A logo of the clinic ({@code clinic_logo}, V026, ADR 0036): the metadata of an uploaded image whose file is in the
 * storage under {@code {clinic}/logo-uploads/{contentId}} and, once {@link ClinicLogoStatus#CLEAN}, its clean copy under
 * {@code {clinic}/logo/{contentId}}. What was uploaded never changes; the database only lets the application update the
 * checks and delete the row.
 *
 * <p>It is not personal data: no file name is kept, and its rows are deleted for real when replaced or removed.
 */
@Entity
@AuditedEntity(AuditEntityType.CLINIC_LOGO)
@Table(name = "clinic_logo")
public class ClinicLogo extends TenantScopedEntity {

    @Column(name = "content_id", nullable = false, updatable = false)
    private UUID contentId;

    @Convert(converter = MediaTypeConverter.class)
    @Column(name = "media_type", nullable = false, updatable = false, length = 50)
    private DocumentMediaType mediaType;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private long sizeBytes;

    @Column(name = "sha256", nullable = false, updatable = false, length = 64)
    private String sha256;

    @Column(name = "width", nullable = false, updatable = false)
    private int width;

    @Column(name = "height", nullable = false, updatable = false)
    private int height;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ClinicLogoStatus status;

    @Column(name = "scan_attempts", nullable = false)
    private int scanAttempts;

    @Column(name = "next_scan_at")
    private @Nullable Instant nextScanAt;

    @Column(name = "scanned_at")
    private @Nullable Instant scannedAt;

    @Column(name = "scan_signature", length = 200)
    private @Nullable String scanSignature;

    @Column(name = "clean_size_bytes")
    private @Nullable Long cleanSizeBytes;

    @Column(name = "clean_sha256", length = 64)
    private @Nullable String cleanSha256;

    protected ClinicLogo() {}

    private ClinicLogo(
            UUID contentId,
            DocumentMediaType mediaType,
            long sizeBytes,
            String sha256,
            int width,
            int height,
            Instant firstScanAt) {
        this.contentId = contentId;
        this.mediaType = mediaType;
        this.sizeBytes = sizeBytes;
        this.sha256 = sha256;
        this.width = width;
        this.height = height;
        this.status = ClinicLogoStatus.PENDING_SCAN;
        this.nextScanAt = firstScanAt;
    }

    /**
     * A logo whose file was just stored under {@code {clinic}/logo-uploads/{contentId}}, pending its checks.
     *
     * @param firstScanAt when the retry job tries it if the scan right after the upload does not happen
     */
    public static ClinicLogo uploaded(
            UUID contentId,
            DocumentMediaType mediaType,
            long sizeBytes,
            String sha256,
            int width,
            int height,
            Instant firstScanAt) {
        if (mediaType != DocumentMediaType.PNG && mediaType != DocumentMediaType.JPEG) {
            throw new IllegalArgumentException("A logo is a PNG or a JPEG image");
        }
        return new ClinicLogo(
                Objects.requireNonNull(contentId, "contentId"),
                mediaType,
                sizeBytes,
                Objects.requireNonNull(sha256, "sha256"),
                width,
                height,
                Objects.requireNonNull(firstScanAt, "firstScanAt"));
    }

    /** ClamAV found nothing, and the image was encoded again: {@code cleanSizeBytes} and its SHA-256 are the copy's. */
    public void cleaned(long cleanSizeBytes, String cleanSha256, Instant at) {
        finish(ClinicLogoStatus.CLEAN, null, at);
        this.cleanSizeBytes = cleanSizeBytes;
        this.cleanSha256 = Objects.requireNonNull(cleanSha256, "cleanSha256");
    }

    /** ClamAV found {@code signature}. */
    public void scannedInfected(String signature, Instant at) {
        finish(ClinicLogoStatus.INFECTED, Objects.requireNonNull(signature, "signature"), at);
    }

    /** ClamAV could not check it, or the retries ran out. */
    public void scanFailed(@Nullable String signature, Instant at) {
        finish(ClinicLogoStatus.SCAN_FAILED, signature, at);
    }

    /** Clean for ClamAV, but it could not be decoded as an image. */
    public void invalidImage(Instant at) {
        finish(ClinicLogoStatus.INVALID_IMAGE, null, at);
    }

    /** ClamAV did not answer: it stays pending and is tried again at {@code nextAt}. */
    public void scanNotDone(Instant nextAt) {
        requirePending();
        scanAttempts++;
        nextScanAt = Objects.requireNonNull(nextAt, "nextAt");
    }

    private void finish(ClinicLogoStatus finalStatus, @Nullable String signature, Instant at) {
        requirePending();
        scanAttempts++;
        status = finalStatus;
        scanSignature = signature;
        scannedAt = Objects.requireNonNull(at, "at");
        nextScanAt = null;
    }

    private void requirePending() {
        if (status.isFinal()) {
            throw new IllegalStateException("The checks of logo " + getId() + " are already final");
        }
    }

    public UUID getContentId() {
        return contentId;
    }

    public DocumentMediaType getMediaType() {
        return mediaType;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public String getSha256() {
        return sha256;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    public ClinicLogoStatus getStatus() {
        return status;
    }

    public int getScanAttempts() {
        return scanAttempts;
    }

    public @Nullable Instant getNextScanAt() {
        return nextScanAt;
    }

    public @Nullable Instant getScannedAt() {
        return scannedAt;
    }

    public @Nullable String getScanSignature() {
        return scanSignature;
    }

    public @Nullable Long getCleanSizeBytes() {
        return cleanSizeBytes;
    }

    public @Nullable String getCleanSha256() {
        return cleanSha256;
    }
}
