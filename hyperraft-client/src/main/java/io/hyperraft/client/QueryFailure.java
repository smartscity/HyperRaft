package io.hyperraft.client;

import io.hyperraft.transport.rpc.QueryStatus;

/**
 * Explicit Query outcome; timeout and lost response are safe to retry.
 */
public final class QueryFailure extends RuntimeException {
    private final QueryStatus status;

    public QueryFailure(QueryStatus status) {
        this(status, null);
    }

    public QueryFailure(QueryStatus status, Throwable cause) {
        super(status.name(), cause);
        this.status = status;
    }

    public QueryStatus status() { return status; }
}
