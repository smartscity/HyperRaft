package io.hyperraft.benchmark;

import io.hyperraft.benchmark.account.AccountLoadTarget;
import io.hyperraft.benchmark.account.AccountStateMachine;
import java.util.List;

/**
 * Read-only evidence boundary for the bounded four-way account comparison.
 */
interface AccountComparisonTarget extends AccountLoadTarget {
    enum Mode { NORMAL, PRECOMPUTED }

    /**
     * Returns actual native options when the adapter exposes them for validation.
     */
    default java.util.Map<String, Object> nativeSettings() {
        return java.util.Map.of();
    }

    /**
     * Projects native startup progress for first-business-request qualification.
     */
    SingleWriteReadiness.Snapshot readiness();

    long committedIndex();

    List<AccountStateMachine> machines();
}
