package es.crisbr.dentasoft.audit.internal;

import es.crisbr.dentasoft.audit.AuditActorType;
import es.crisbr.dentasoft.audit.AuditEntityType;
import es.crisbr.dentasoft.audit.AuditedListRead;
import es.crisbr.dentasoft.shared.Logging;
import es.crisbr.dentasoft.shared.PageLimits;
import es.crisbr.dentasoft.shared.UserDirectory;
import es.crisbr.dentasoft.shared.UserDirectory.UserProfile;
import es.crisbr.dentasoft.shared.UserDirectoryUnavailableException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * The active clinic's audit log, which only its {@code ADMIN_CLINICA} consults (M01-T09, ADR 0012), in Configuración ›
 * Seguridad y auditoría, and exports to CSV. Reading it is recorded too, as a read of the clinic's {@link
 * AuditEntityType#AUDIT_LOG} or, for an export, {@link AuditEntityType#AUDIT_LOG_EXPORT}: if that entry cannot be
 * written, nothing read is returned.
 *
 * <p>The names and emails of the users who acted come from {@link UserDirectory}, once per page and only for the
 * users on it. If it does not answer, the entries still come, with the ids alone. Nothing here runs inside a
 * transaction: each read takes one of its own ({@link AuditLogReader}), and the directory is called after it.
 */
@Service
@PreAuthorize("hasRole('ADMIN_CLINICA')")
public class AuditLogEntries {

    /** The most entries one export holds: beyond it, the filters must be narrower. */
    public static final int MAX_EXPORT_ENTRIES = 10_000;

    private static final Logger log = LoggerFactory.getLogger(AuditLogEntries.class);

    private final AuditLogReader reader;
    private final UserDirectory users;

    AuditLogEntries(AuditLogReader reader, UserDirectory users) {
        this.reader = reader;
        this.users = users;
    }

    /**
     * One page of the entries that match {@code filter}, newest first. The order is fixed, so the page may not be
     * sorted.
     *
     * @throws InvalidAuditLogPeriodException if the period ends before it begins
     */
    @AuditedListRead(AuditEntityType.AUDIT_LOG)
    public Page<AuditLogEntry> list(AuditLogFilter filter, Pageable pageable) {
        if (filter.endsBeforeItBegins()) {
            throw new InvalidAuditLogPeriodException();
        }
        Page<AuditLogReader.StoredEntry> page = reader.page(filter, PageLimits.bounded(pageable, Set.of()));
        Map<UUID, UserProfile> profiles = profilesOf(page.getContent());
        return page.map(entry -> AuditLogEntry.of(entry, actor(entry, profiles)));
    }

    /**
     * Every entry that matches {@code filter}, newest first, for the CSV export; recorded as a read of the clinic's
     * {@link AuditEntityType#AUDIT_LOG_EXPORT}.
     *
     * @throws InvalidAuditLogPeriodException if the period ends before it begins
     * @throws AuditLogExportTooLargeException if more than {@link #MAX_EXPORT_ENTRIES} match
     */
    @AuditedListRead(AuditEntityType.AUDIT_LOG_EXPORT)
    public List<AuditLogEntry> export(AuditLogFilter filter) {
        if (filter.endsBeforeItBegins()) {
            throw new InvalidAuditLogPeriodException();
        }
        List<AuditLogReader.StoredEntry> stored = reader.first(filter, MAX_EXPORT_ENTRIES + 1);
        if (stored.size() > MAX_EXPORT_ENTRIES) {
            throw new AuditLogExportTooLargeException();
        }
        Map<UUID, UserProfile> profiles = profilesOf(stored);
        return stored.stream()
                .map(entry -> AuditLogEntry.of(entry, actor(entry, profiles)))
                .toList();
    }

    /** The profiles of the users among {@code entries}, or none if the directory does not answer. */
    Map<UUID, UserProfile> profilesOf(Collection<AuditLogReader.StoredEntry> entries) {
        Set<UUID> userIds = entries.stream()
                .filter(entry -> entry.actorType() == AuditActorType.USER)
                .map(AuditLogReader.StoredEntry::actorId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        try {
            return users.profiles(userIds);
        } catch (UserDirectoryUnavailableException unavailable) {
            log.warn(
                    "The user directory did not answer; the audit log goes without names",
                    Logging.redacted(unavailable));
            return Map.of();
        }
    }

    static @Nullable UserProfile actor(AuditLogReader.StoredEntry entry, Map<UUID, UserProfile> profiles) {
        return entry.actorType() == AuditActorType.USER && entry.actorId() != null
                ? profiles.get(entry.actorId())
                : null;
    }
}
