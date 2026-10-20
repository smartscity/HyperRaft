package io.hyperraft.control.observation;

import io.hyperraft.core.identity.GroupId;

/**
 * Reads one Group on a shared Control observation worker.
 *
 * <p>Implementations bound remote work and honor interruption. Results are for
 * presentation only and must never be consumed by mutation reconciliation.
 */
@FunctionalInterface
public interface InventorySource {
    ObservedGroup observe(GroupId groupId) throws InterruptedException;

    /**
     * Reads optional S1 state using the same bounded observation worker.
     */
    default ReplicaStateObservation observeReplicaState(GroupId groupId) throws InterruptedException {
        return ReplicaStateObservation.unavailable(groupId);
    }
}
