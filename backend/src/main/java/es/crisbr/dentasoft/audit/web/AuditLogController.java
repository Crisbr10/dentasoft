package es.crisbr.dentasoft.audit.web;

import es.crisbr.dentasoft.audit.AuditAction;
import es.crisbr.dentasoft.audit.AuditEntityType;
import es.crisbr.dentasoft.audit.internal.AuditLogEntries;
import es.crisbr.dentasoft.audit.internal.AuditLogEntry;
import es.crisbr.dentasoft.audit.internal.AuditLogFilter;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PagedModel;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The active clinic's audit log (M01-T09), for its {@code ADMIN_CLINICA}: authorization, and the entry that records
 * each consultation, live in {@link AuditLogEntries}.
 */
@RestController
@RequestMapping(AuditLogController.PATH)
class AuditLogController {

    static final String PATH = "/api/v1/clinic/audit-log";

    private final AuditLogEntries entries;

    AuditLogController(AuditLogEntries entries) {
        this.entries = entries;
    }

    /**
     * One page of the entries, newest first; the order is fixed, so {@code sort} is rejected.
     *
     * <p>Each consultation adds an entry of its own, newer than all the others. To page through the log without
     * repeating entries, keep the same {@code to} for every page, such as the moment the first one was asked for.
     *
     * @param actorId only the entries of this user
     * @param action only the entries of this action
     * @param entityType only the entries about this kind of record
     * @param from only the entries from this instant on (ISO 8601)
     * @param to only the entries before this instant (ISO 8601)
     */
    @GetMapping
    PagedModel<AuditLogEntry> list(
            @RequestParam(required = false) @Nullable UUID actorId,
            @RequestParam(required = false) @Nullable AuditAction action,
            @RequestParam(required = false) @Nullable AuditEntityType entityType,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) @Nullable Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) @Nullable Instant to,
            Pageable pageable) {
        return new PagedModel<>(entries.list(new AuditLogFilter(actorId, action, entityType, from, to), pageable));
    }
}
