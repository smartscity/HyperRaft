package io.hyperraft.storage.file;

import java.util.Objects;

/**
 * Typed local publication or admission rejection, without parsing exception messages.
 */
public final class HostingCatalogFailure extends IllegalStateException {
    public enum Reason {
        PRECONDITION_CHANGED,
        AUTHORITY_MISMATCH,
        GOVERNANCE_NOT_ENABLED,
        STORAGE_UNAVAILABLE,
        CAPACITY_EXCEEDED
    }

    private final Reason reason;

    public HostingCatalogFailure(Reason reason) {
        super(Objects.requireNonNull(reason).name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
