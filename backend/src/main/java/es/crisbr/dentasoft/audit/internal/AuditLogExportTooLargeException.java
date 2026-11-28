package es.crisbr.dentasoft.audit.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** More entries match than one export may hold ({@link AuditLogEntries#MAX_EXPORT_ENTRIES}): 400. */
public class AuditLogExportTooLargeException extends ErrorResponseException {

    public AuditLogExportTooLargeException() {
        super(HttpStatus.BAD_REQUEST, null);
    }

    @Override
    public String getTitleMessageCode() {
        return "problemDetail.audit-log-export-too-large.title";
    }

    @Override
    public String getDetailMessageCode() {
        return "problemDetail.audit-log-export-too-large.detail";
    }

    @Override
    public Object[] getDetailMessageArguments() {
        return new Object[] {AuditLogEntries.MAX_EXPORT_ENTRIES};
    }
}
