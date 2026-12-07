package es.crisbr.dentasoft.documents;

/** No object is stored under the key. */
public class StoredObjectNotFoundException extends DocumentStorageException {

    public StoredObjectNotFoundException(StorageKey key) {
        super("No object is stored under " + key);
    }
}
