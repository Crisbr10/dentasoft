package app.dentasoft.documents.web;

import app.dentasoft.documents.ClinicLogoState;
import app.dentasoft.documents.ClinicLogos;
import app.dentasoft.documents.DownloadUrl;
import app.dentasoft.documents.internal.ClinicLogoUploads;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The active clinic's logo (M05-T06, ADR 0036): every member sees it; its administrator uploads and removes it. */
@RestController
@RequestMapping(ClinicLogoController.PATH)
class ClinicLogoController {

    static final String PATH = "/api/v1/clinic/logo";

    private final ClinicLogos logos;
    private final ClinicLogoUploads uploads;

    ClinicLogoController(ClinicLogos logos, ClinicLogoUploads uploads) {
        this.logos = logos;
        this.uploads = uploads;
    }

    /** The logo in use, if any, and the status of a newer upload: being checked, or why it was refused. */
    @GetMapping
    ClinicLogoState getClinicLogo() {
        return logos.state();
    }

    /**
     * Uploads a new logo: the image is the raw body ({@code application/octet-stream}, with its {@code
     * Content-Length}), a PNG or a JPEG by its content, 2 MB and 2000 × 2000 pixels at most by default. The logo in use
     * stays until the new one is scanned and cleaned.
     */
    @PutMapping(consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ClinicLogoState uploadClinicLogo(HttpServletRequest request) throws IOException {
        return uploads.upload(request.getContentLengthLong(), request.getInputStream());
    }

    /**
     * A signed URL that shows the logo in use as {@code image/png}, for 2 minutes by default. Not audited: the logo is
     * not personal data. Limited per user like the URLs of documents.
     */
    @PostMapping("/download-url")
    ClinicLogoDownloadUrlResponse issueClinicLogoDownloadUrl() {
        DownloadUrl url = logos.downloadUrl();
        return new ClinicLogoDownloadUrlResponse(url.uri(), url.expiresAt());
    }

    /** Removes the logo, with its files: a logo is not clinical data. */
    @DeleteMapping
    ResponseEntity<Void> removeClinicLogo() {
        uploads.remove();
        return ResponseEntity.noContent().build();
    }
}
