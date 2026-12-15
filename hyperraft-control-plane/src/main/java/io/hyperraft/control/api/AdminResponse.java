package io.hyperraft.control.api;

import io.hyperraft.control.operation.OperationView;

/**
 * Carries a projected Admin payload to the single HTTP response writer.
 */
record AdminResponse(int status, Object body) {
    static AdminResponse ok(Object body) {
        return new AdminResponse(200, body);
    }

    static AdminResponse accepted(OperationView operation) {
        return new AdminResponse(202, AdminApiViews.operation(operation));
    }
}
