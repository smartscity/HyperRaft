package io.hyperraft.runtime.state;

import io.hyperraft.core.identity.GroupId;

public record ApplyView(GroupId groupId, long lastLogIndex, long commitIndex,
                        long appliedIndex, ApplyStatus status, long failedIndex,
                        String failure, boolean pendingApply, int executionStripe,
                        long slowApplyCount, long slowApplyIndex,
                        long slowApplyNanos) {
}
