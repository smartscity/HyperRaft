package io.hyperraft.server.query;

import io.hyperraft.transport.rpc.QueryStatus;

/**
 * Failure at the business Query/codec boundary, with explicit wire status
 * semantics.
 */
final class QueryExecutionFailure extends RuntimeException {
    private final QueryStatus status;

    QueryExecutionFailure(QueryStatus status, Throwable cause) {
        super(status.name(), cause);
        this.status = status;
    }

    QueryStatus status() {
        return status;
    }
}
