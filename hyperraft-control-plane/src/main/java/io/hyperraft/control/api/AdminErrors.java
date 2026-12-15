package io.hyperraft.control.api;

import io.hyperraft.control.leadership.LeadershipTransferJournal.JournalLookupFailure;
import io.hyperraft.control.leadership.TransferControlFailure;
import io.hyperraft.control.node.ControlMetadataFailure;
import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.control.placement.PlacementFailure;
import io.hyperraft.control.rebalance.plan.GovernedRpcFailure;
import io.hyperraft.control.rebalance.plan.RebalancePlanFailure;
import io.hyperraft.control.security.AuthorizationFailure;
import io.hyperraft.control.security.ControlPrincipal;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;

/**
 * Maps typed failures to the public Admin v1 envelope. Only a caller with
 * access to the entire blocking operation may receive its identifier.
 */
@RequiredArgsConstructor
final class AdminErrors {
    private static final System.Logger LOG = System.getLogger(AdminApiHandler.class.getName());

    private final OperationCatalog catalog;

    /**
     * Keeps HTTP status and retry guidance independent of exception text.
     */
    AdminResponse response(ControlPrincipal principal, RuntimeException failure) {
        return switch (failure) {
            case AuthorizationFailure denied -> error(403, "NOT_AUTHORIZED");
            case JournalLookupFailure lookup -> error(
                    lookup.reason() == JournalLookupFailure.Reason.ARCHIVED ? 410 : 404,
                    lookup.reason().name());
            case TransferControlFailure transfer -> transferError(transfer);
            case RebalancePlanFailure plan -> planError(plan);
            case ControlMetadataFailure unavailable -> error(503, "GOVERNANCE_STORE_UNAVAILABLE");
            case PlacementFailure placement -> error(409, "PLACEMENT_" + placement.reason().name());
            case ControlFailure control -> controlError(principal, control);
            case IllegalArgumentException invalid -> error(400, "INVALID_REQUEST");
            default -> internalError(failure);
        };
    }

    private static AdminResponse transferError(TransferControlFailure failure) {
        int status = switch (failure.reason()) {
            case BACKPRESSURE -> 429;
            case CAPABILITY_NOT_AVAILABLE -> 503;
            default -> 409;
        };
        boolean retryable = switch (failure.reason()) {
            case BACKPRESSURE, TARGET_UNAVAILABLE -> true;
            default -> false;
        };
        return new AdminResponse(status, envelope(failure.reason().name(), retryable));
    }

    private AdminResponse controlError(ControlPrincipal principal, ControlFailure failure) {
        boolean retryable = switch (failure.code()) {
            case BACKPRESSURE, TARGET_UNAVAILABLE, TIMEOUT, INDETERMINATE, NOT_LEADER -> true;
            default -> false;
        };
        var result = envelope(failure.code().name(), retryable);
        String blocker = catalog.visibleBlocker(principal, failure.blockingOperation());
        if (blocker != null) {
            result.put("blockingOperationId", blocker);
        }
        return new AdminResponse(status(failure.code()), result);
    }

    private static AdminResponse planError(RebalancePlanFailure failure) {
        int status = switch (failure.reason()) {
            case NOT_FOUND -> 404;
            case PLAN_EXPIRED -> 410;
            case PLAN_STORE_FULL -> 429;
            case CAPABILITY_NOT_AVAILABLE, EVIDENCE_UNAVAILABLE, CONTROL_STOPPED -> 503;
            default -> 409;
        };
        var result = envelope(failure.reason().name(), false);
        if (failure.revision() != null) {
            result.put("operationRevision", Long.toString(failure.revision()));
        }
        if (failure.conflict() != null) {
            result.put("conflict", failure.conflict());
        }
        return new AdminResponse(status, result);
    }

    private static AdminResponse internalError(RuntimeException failure) {
        // Keep credentials, request bodies and exception messages out of diagnostics.
        LOG.log(System.Logger.Level.ERROR, "Unhandled Admin API failure: type={0}, stack={1}, rejection={2}",
                failure.getClass().getName(), Arrays.toString(failure.getStackTrace()),
                failure instanceof GovernedRpcFailure rejected
                        ? rejected.status().name() + "/" + rejected.reason() : "N/A");
        return error(500, "INTERNAL_ERROR");
    }

    private static int status(ControlFailure.Code code) {
        return switch (code) {
            case INVALID_REQUEST -> 400;
            case NOT_FOUND -> 404;
            case NOT_LEADER, OPERATION_CONFLICT, VIEW_EXPIRED, INDETERMINATE -> 409;
            case BACKPRESSURE -> 429;
            case TARGET_UNAVAILABLE, STOPPED -> 503;
            case TIMEOUT -> 504;
            case INTERNAL_ERROR -> 500;
        };
    }

    static AdminResponse error(int status, String code) {
        return new AdminResponse(status, envelope(code, false));
    }

    private static Map<String, Object> envelope(String code, boolean retryable) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", code);
        out.put("message", code.replace('_', ' '));
        out.put("resource", null);
        out.put("operationId", null);
        out.put("retryable", retryable);
        return out;
    }
}
