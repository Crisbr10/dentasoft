package app.dentasoft.documents;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * A {@link DocumentStorage} in memory for the API tests: it keeps what is stored and checks the declared length like
 * the real one ({@code S3DocumentStorageTests} covers that one against SeaweedFS). {@link #afterStore} lets a test act
 * between the upload and the document's row.
 */
public class InMemoryDocumentStorage implements DocumentStorage {

    private final Map<StorageKey, Stored> objects = new ConcurrentHashMap<>();
    private volatile Consumer<StorageKey> afterStore = key -> {};

    /** The stored content and its type. */
    public record Stored(byte[] content, String contentType) {}

    /** What a download URL was asked for. */
    public record Signed(
            StorageKey key,
            String downloadName,
            String contentType,
            DownloadDisposition disposition,
            DownloadUrlLifetime lifetime) {}

    private final List<Signed> signed = new CopyOnWriteArrayList<>();

    /** Registers it as the storage of the application. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Configuration {
        @Bean
        @Primary
        InMemoryDocumentStorage inMemoryDocumentStorage() {
            return new InMemoryDocumentStorage();
        }
    }

    @Override
    public StoredObject store(StorageKey key, InputStream content, long sizeBytes, String contentType) {
        byte[] bytes;
        try {
            bytes = content.readNBytes((int) Math.min(Integer.MAX_VALUE, sizeBytes + 1));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (bytes.length != sizeBytes) {
            throw new DocumentStorageException("The content of " + key + " does not have the declared length");
        }
        if (objects.putIfAbsent(key, new Stored(bytes, contentType)) != null) {
            throw new DocumentStorageException("Object " + key + " already exists");
        }
        afterStore.accept(key);
        return new StoredObject(key, sizeBytes, sha256(bytes));
    }

    @Override
    public InputStream open(StorageKey key) {
        Stored stored = objects.get(key);
        if (stored == null) {
            throw new StoredObjectNotFoundException(key);
        }
        return new ByteArrayInputStream(stored.content());
    }

    @Override
    public DownloadUrl downloadUrl(
            StorageKey key,
            String downloadName,
            String contentType,
            DownloadDisposition disposition,
            DownloadUrlLifetime lifetime) {
        signed.add(new Signed(key, downloadName, contentType, disposition, lifetime));
        return new DownloadUrl(
                URI.create("https://s3.dentasoft.test/" + key.value()),
                Instant.now().plus(Duration.ofMinutes(5)));
    }

    /** Deletes the object, as the deletion of the logo's objects does (M05-T06): not part of {@link DocumentStorage}. */
    public void remove(StorageKey key) {
        objects.remove(key);
    }

    public Map<StorageKey, Stored> objects() {
        return Map.copyOf(objects);
    }

    /** The download URLs signed, in order. */
    public List<Signed> signed() {
        return List.copyOf(signed);
    }

    public void afterStore(Consumer<StorageKey> action) {
        this.afterStore = action;
    }

    /** Forgets everything stored and the action after storing. */
    public void clear() {
        objects.clear();
        signed.clear();
        afterStore = key -> {};
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
