package app.dentasoft.documents.internal;

import app.dentasoft.documents.DocumentStorageException;
import app.dentasoft.documents.InMemoryDocumentStorage;
import app.dentasoft.documents.StorageKey;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/**
 * {@link LogoObjects} over {@link InMemoryDocumentStorage}, for the API tests: it makes the same checks as the real
 * one ({@link S3LogoObjectsTests} covers that one against SeaweedFS) and can be told to fail.
 */
public class InMemoryLogoObjects implements LogoObjects {

    private final InMemoryDocumentStorage storage;
    private final List<StorageKey> deleted = new CopyOnWriteArrayList<>();
    private volatile boolean failing;

    InMemoryLogoObjects(InMemoryDocumentStorage storage) {
        this.storage = storage;
    }

    /** Registers it, with {@link InMemoryDocumentStorage}, as the storage of the application. */
    @TestConfiguration(proxyBeanMethods = false)
    @Import(InMemoryDocumentStorage.Configuration.class)
    public static class Configuration {
        @Bean
        @Primary
        InMemoryLogoObjects inMemoryLogoObjects(InMemoryDocumentStorage storage) {
            return new InMemoryLogoObjects(storage);
        }
    }

    @Override
    public void delete(StorageKey key) {
        LogoObjects.requireLogoOfActiveClinic(key);
        if (failing) {
            throw new DocumentStorageException("Made to fail by the test: " + key);
        }
        storage.remove(key);
        deleted.add(key);
    }

    /** The keys deleted, in order. */
    public List<StorageKey> deleted() {
        return List.copyOf(deleted);
    }

    /** Makes every deletion fail, or work again. */
    public void failing(boolean failing) {
        this.failing = failing;
    }

    public void clear() {
        deleted.clear();
        failing = false;
    }
}
