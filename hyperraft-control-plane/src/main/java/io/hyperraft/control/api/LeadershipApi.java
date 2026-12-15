package io.hyperraft.control.api;

import com.fasterxml.jackson.databind.JsonNode;
import io.hyperraft.control.leadership.LeadershipControl;
import io.hyperraft.control.leadership.TransferControlFailure;
import io.hyperraft.control.leadership.TransferReason;
import io.hyperraft.control.leadership.TransferRecovery;
import io.hyperraft.control.operation.OperationHistory;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;

import static io.hyperraft.control.api.AdminRequest.missing;
import static io.hyperraft.control.api.AdminRequestBody.fields;
import static io.hyperraft.control.api.AdminRequestBody.required;
import static io.hyperraft.control.api.AdminResponse.ok;

/**
 * Maps S1 transfer commands to their existing Group or operation identity.
 * Recovery never prepares another transfer or resends the original command.
 */
@RequiredArgsConstructor
final class LeadershipApi {
    private final LeadershipControl leadership;

    AdminResponse prepare(AdminRequest request, GroupId group) throws IOException {
        requireLeadership();
        var input = request.body();
        fields(input, Set.of("target"));
        NodeId target = new NodeId(required(input, "target"));
        var prepared = leadership.prepare(request.principal(), group, target, request.idempotencyKey());
        return new AdminResponse(202, LeadershipApiViews.detail(prepared));
    }

    /**
     * Resolves the closed transfer routes before generic operation lookup.
     */
    AdminResponse action(AdminRequest request) throws IOException {
        return switch (request.path().get(2)) {
            case "leadership" -> get(request.principal(), operationId(request, "GET"));
            case "execute-transfer" -> {
                UUID id = operationId(request, "POST");
                fields(request.body(), Set.of());
                var result = leadership.execute(request.principal(), id, request.idempotencyKey());
                yield new AdminResponse(202, LeadershipApiViews.detail(result));
            }
            case "leadership-recovery" -> recover(request, operationId(request, "POST"));
            default -> throw missing();
        };
    }

    private UUID operationId(AdminRequest request, String method) {
        requireLeadership();
        if (!request.query().isEmpty()) {
            throw new IllegalArgumentException("transfer query");
        }
        UUID id = UUID.fromString(request.path().get(1));
        request.require(method, 3);
        return id;
    }

    private AdminResponse recover(AdminRequest request, UUID id) throws IOException {
        JsonNode input = request.body();
        fields(input, Set.of("mode", "expectedRevision"));
        String value = input.has("expectedRevision") ? required(input, "expectedRevision") : null;
        if (value != null && !value.matches("[0-9]+")) {
            throw new IllegalArgumentException("invalid revision");
        }
        Long revision = value == null ? null : Long.valueOf(value);
        var mode = TransferRecovery.Mode.valueOf(required(input, "mode"));
        var result = leadership.recover(request.principal(), id, mode, request.idempotencyKey(), revision);
        return new AdminResponse(202, LeadershipApiViews.detail(result));
    }

    boolean contains(UUID id) {
        return leadership != null && leadership.contains(id);
    }

    AdminResponse get(ControlPrincipal principal, UUID id) {
        return ok(LeadershipApiViews.detail(leadership.get(principal, id)));
    }

    AdminResponse cancel(ControlPrincipal principal, UUID id) {
        return ok(LeadershipApiViews.detail(leadership.cancel(principal, id)));
    }

    OperationHistory history(ControlPrincipal principal, UUID id) {
        return leadership.history(principal, id);
    }

    private void requireLeadership() {
        if (leadership == null) {
            throw new TransferControlFailure(TransferReason.CAPABILITY_NOT_AVAILABLE);
        }
    }
}
