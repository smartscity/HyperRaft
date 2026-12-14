package io.hyperraft.control.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Objects;
import java.util.UUID;

/**
 * Binds single-Control governance to an explicitly initialized durable store.
 *
 * <p>The operator maintains the declared protocol floor across every Voter and
 * replacement binary. It permits reuse of persisted positive capability checks;
 * it never substitutes for the initial checks or enables Control multi-instance HA.
 */
public record GovernanceConfig(UUID storeId, boolean initialize, int maintainedAdminVersionFloor,
                               @JsonInclude(JsonInclude.Include.NON_NULL) MultiCenterConfig multiCenter) {
    public GovernanceConfig {
        Objects.requireNonNull(storeId, "storeId");
        if (maintainedAdminVersionFloor < 6) {
            throw new IllegalArgumentException("ticketed governance requires Admin version 6 or later");
        }
        if (multiCenter != null && maintainedAdminVersionFloor < 7) {
            throw new IllegalArgumentException("multi-center placement requires governed Rebalance");
        }
    }

    /**
     * Retains the original governance settings without any protected Groups.
     */
    public GovernanceConfig(UUID storeId, boolean initialize, int maintainedAdminVersionFloor) {
        this(storeId, initialize, maintainedAdminVersionFloor, null);
    }
}
