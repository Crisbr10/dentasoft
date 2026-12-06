package es.crisbr.dentasoft.patients.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * The patient has no allergy in use with that id: 404. Withdrawn allergies, other patients' and other clinics' are not
 * found either.
 */
public class AllergyNotFoundException extends ErrorResponseException {

    AllergyNotFoundException() {
        super(HttpStatus.NOT_FOUND, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.allergy-not-found.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.allergy-not-found.detail";
    }
}
