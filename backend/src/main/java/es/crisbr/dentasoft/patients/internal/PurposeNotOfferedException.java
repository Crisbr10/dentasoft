package es.crisbr.dentasoft.patients.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** The clinic does not offer the consent's purpose: 409. Nothing is granted for it until the clinic offers it again; revoking is still allowed. */
public class PurposeNotOfferedException extends ErrorResponseException {

    PurposeNotOfferedException() {
        super(HttpStatus.CONFLICT, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.purpose-not-offered.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.purpose-not-offered.detail";
    }
}
