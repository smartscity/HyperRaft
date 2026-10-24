package io.hyperraft.control.api;

import io.hyperraft.control.leadership.LeadershipControl;
import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.operation.OperationStatus;
import io.hyperraft.control.operation.OperationType;
import io.hyperraft.control.operation.OperationView;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Map;

/**
 * Merges bounded diagnostic views while each capability retains its authoritative lifecycle.
 */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class OperationCatalog {
    private final OperationCoordinator operations;
    private final LeadershipControl leadership;
    private final io.hyperraft.control.rebalance.plan.RebalancePlanControl rebalance;

    /**
     * Returns a conflict link only when the complete blocking operation is readable.
     */
    String visibleBlocker(ControlPrincipal principal, io.hyperraft.control.operation.OperationId id) {
        if (principal == null || id == null) {
            return null;
        }
        try {
            if (rebalance != null && rebalance.contains(id.value())) {
                rebalance.get(principal, id.value());
            } else if (leadership != null && leadership.contains(id.value())) {
                leadership.get(principal, id.value());
            } else {
                operations.get(principal, id);
            }
            return id.value().toString();
        } catch (RuntimeException unavailableOrForbidden) {
            return null;
        }
    }

    Map<String, Object> page(ControlPrincipal principal, ControlResource scope,
                             OperationType type, OperationStatus status, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        var values = new ArrayList<OperationView>();
        // The generic registry is capped at 4096. This is a diagnostic snapshot,
        // not a consistent view token or authority for executing mutations.
        for (int start = 0; start < 4096; start += 100) {
            var page = operations.list(principal, scope, type, status, start, 100);
            values.addAll(page);
            if (page.size() < 100) {
                break;
            }
        }
        if (leadership != null) {
            leadership.list(principal, scope).stream().map(view -> view.operation())
                    .filter(view -> (type == null || type == view.type())
                            && (status == null || status == view.status())).forEach(values::add);
        }
        if (rebalance != null) {
            rebalance.list(principal, scope).stream()
                    .map(operation -> RebalanceApiViews.operation(operation, rebalance.operationPlan(principal, operation.operationId())))
                    .filter(view -> (type == null || type == view.type())
                            && (status == null || status == view.status())).forEach(values::add);
        }
        values.sort(Comparator.comparing(OperationView::submittedAt).reversed()
                .thenComparing(view -> view.id().value()));
        return Map.of("items", values.stream().skip(offset).limit(limit)
                        .map(AdminApiViews::operation).toList(),
                "offset", offset, "limit", limit, "total", values.size());
    }
}
