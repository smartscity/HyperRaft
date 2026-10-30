package io.hyperraft.benchmark;

import io.hyperraft.benchmark.account.AccountLoadTarget;
import io.hyperraft.benchmark.account.AccountStateMachine;
import java.util.List;

/**
 * Read-only evidence boundary for the bounded four-way account comparison.
 */
interface AccountComparisonTarget extends AccountLoadTarget {
    enum Mode { NORMAL, PRECOMPUTED }

    long committedIndex();

    List<AccountStateMachine> machines();
}
