package io.hyperraft.control.api;

import io.hyperraft.control.leadership.LeadershipTransferView;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Maps safe transfer projections onto versioned JSON with lossless 64-bit values.
 */
final class LeadershipApiViews {
    private LeadershipApiViews() {}

    static Map<String, Object> detail(LeadershipTransferView view) {
        Map<String, Object> out = new LinkedHashMap<>(AdminApiViews.operation(view.operation()));
        out.put("target", view.target());
        out.put("sourceLeader", view.sourceLeader());
        out.put("sourceTerm", view.sourceTerm());
        out.put("phase", view.phase());
        out.put("sendState", view.sendState());
        out.put("result", view.result());
        out.put("reason", view.reason());
        out.put("resolution", view.resolution());
        out.put("retryAdmission", view.retryAdmission());
        out.put("blockingOperationId", view.blockingOperationId());
        out.put("observedLeader", view.observedLeader());
        out.put("observedTerm", view.observedTerm());
        out.put("observedAt", view.observedAt());
        out.put("readiness", view.readiness());
        out.put("elapsedMillis", view.elapsedMillis());
        out.put("operationRevision", view.operationRevision());
        out.put("recovery", view.recovery());
        out.put("attemptActive", view.attemptActive());
        out.put("allowedRecoveryModes", view.allowedRecoveryModes());
        return out;
    }
}
