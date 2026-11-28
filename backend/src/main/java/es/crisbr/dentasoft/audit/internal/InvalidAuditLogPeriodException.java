package es.crisbr.dentasoft.audit.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** The audit log was asked for a period that ends before it begins: 400. */
public class InvalidAuditLogPeriodException extends ErrorResponseException {

    public InvalidAuditLogPeriodException() {
        super(HttpStatus.BAD_REQUEST, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.audit-log-period.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.audit-log-period.detail";
    }
}
