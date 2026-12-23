package app.dentasoft.scheduling.internal;

import app.dentasoft.tenancy.TenantContext;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * One change at a time in the agenda of a practitioner or a room (ADR 0038): the database no longer refuses every
 * overlap by itself, so the check and the write need a lock around them. It is an advisory lock of PostgreSQL ({@code
 * pg_advisory_xact_lock}), held until the transaction ends, that blocks no row: editing the practitioner's record or
 * the room meanwhile does not wait.
 *
 * <p>And one request at a time with the same idempotency key (ADR 0042), so a repeated one finds what the first gave.
 *
 * <p>The key comes from the active clinic, the kind and the id, so nothing of another clinic waits. Two ids whose keys
 * were the same would only wait for each other for no reason.
 */
@Component
class AgendaLocks {

    private final JdbcClient jdbc;

    AgendaLocks(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Locks every practitioner and room a change touches, the ones before and after it, all in one call. Always in the
     * order of their keys, whatever the order given, so two changes that touch the same ones never wait for each
     * other. Call it once per transaction, before reading what it protects.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(Collection<UUID> practitioners, Collection<UUID> rooms) {
        lock(practitioners, rooms, List.of());
    }

    /**
     * As {@link #lock(Collection, Collection)}, with the idempotency keys of the request too. They have no turn of
     * their own: they are sorted among the others.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(Collection<UUID> practitioners, Collection<UUID> rooms, Collection<UUID> idempotencyKeys) {
        for (long key : keys(TenantContext.current(), practitioners, rooms, idempotencyKeys)) {
            jdbc.sql("SELECT pg_advisory_xact_lock(:key)")
                    .param("key", key)
                    .query((row, rowNumber) -> key)
                    .single();
        }
    }

    /** The keys to lock, in order and each once. */
    static List<Long> keys(
            UUID clinic, Collection<UUID> practitioners, Collection<UUID> rooms, Collection<UUID> idempotencyKeys) {
        return Stream.of(
                        practitioners.stream().map(id -> key(clinic, "practitioner", id)),
                        rooms.stream().map(id -> key(clinic, "room", id)),
                        idempotencyKeys.stream().map(id -> key(clinic, "request", id)))
                .flatMap(Function.identity())
                .distinct()
                .sorted()
                .toList();
    }

    private static long key(UUID clinic, String kind, UUID id) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(("agenda:" + kind + ":" + clinic + ":" + id).getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.wrap(hash).getLong();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java platform has SHA-256", e);
        }
    }
}
