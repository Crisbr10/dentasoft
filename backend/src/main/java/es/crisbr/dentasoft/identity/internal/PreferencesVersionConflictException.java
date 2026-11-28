package es.crisbr.dentasoft.identity.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * The user's preferences changed since the client read them, as from another browser: 409. The client reloads them
 * and tries again.
 */
public class PreferencesVersionConflictException extends ErrorResponseException {

    PreferencesVersionConflictException() {
        super(HttpStatus.CONFLICT, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.version-conflict.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.version-conflict.detail";
    }
}
