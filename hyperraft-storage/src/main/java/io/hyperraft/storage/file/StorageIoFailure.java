package io.hyperraft.storage.file;

/**
 * Identifies a filesystem operation failure without parsing exception messages.
 */
public final class StorageIoFailure extends IllegalStateException {
    public StorageIoFailure(String action, Throwable cause) {
        super(action, cause);
    }
}
