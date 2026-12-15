package app.dentasoft.documents.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** The active clinic has no logo in use: none was uploaded, or none is clean yet. */
class ClinicLogoNotFoundException extends ErrorResponseException {

    ClinicLogoNotFoundException() {
        super(HttpStatus.NOT_FOUND, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.logo-not-found.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.logo-not-found.detail";
    }
}
