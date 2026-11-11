package io.hyperraft.runtime.state;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.observability.metric.StateObservation;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Owns the dynamic Group to State stripe assignment and recovery admission.
 *
 * <p>A newly attached Group remains unavailable to normal apply/query until
 * its committed prefix has been replayed. A withdrawn Group stops admission
 * before its storage can be removed. Stripe slot reservations are bounded for
 * the process lifetime, including Groups later withdrawn.
 */
final class ApplyGroupRoster {
    private final Map<GroupId, CommittedApply> groups = new ConcurrentHashMap<>();
    private final List<List<ApplyGroup>> assigned;
    private final Set<GroupId> recovering = ConcurrentHashMap.newKeySet();
    private final int maxEntriesPerDrain;
    private final StateObservation observation;

    ApplyGroupRoster(Map<GroupId, LogStorage> logs,
                     Map<GroupId, CommittedEntryApplier> appliers,
                     int stripeCount, int maxEntriesPerDrain) {
        this(logs, appliers, stripeCount, maxEntriesPerDrain,
                StateObservation.disabled());
    }

    ApplyGroupRoster(Map<GroupId, LogStorage> logs,
                     Map<GroupId, CommittedEntryApplier> appliers,
                     int stripeCount, int maxEntriesPerDrain,
                     StateObservation observation) {
        this.maxEntriesPerDrain = maxEntriesPerDrain;
        this.observation = observation;
        assigned = new ArrayList<>(stripeCount);
        for (int index = 0; index < stripeCount; index++) {
            assigned.add(new CopyOnWriteArrayList<>());
        }
        logs.forEach((id, log) -> {
            int stripe = stripeId(id);
            assigned.get(stripe).add(new ApplyGroup(id, log, appliers.get(id), stripe,
                    observation));
        });
    }

    List<ApplyGroup> assigned(int stripe) {
        return assigned.get(stripe);
    }

    void attach(int stripeId, StateStripe stripe) {
        for (ApplyGroup group : assigned.get(stripeId)) {
            groups.put(group.groupId(),
                    new CommittedApply(group, stripe, maxEntriesPerDrain));
        }
    }

    synchronized void register(GroupId id, LogStorage log,
                               CommittedEntryApplier applier, StateStripe stripe) {
        Objects.requireNonNull(id, "groupId");
        Objects.requireNonNull(log, "log");
        Objects.requireNonNull(applier, "applier");
        if (groups.containsKey(id)) {
            throw new IllegalStateException("State Group already present");
        }
        ApplyGroup group = new ApplyGroup(id, log, applier, stripeId(id), observation);
        CommittedApply apply = new CommittedApply(group, stripe, maxEntriesPerDrain);
        stripe.registerGroup();
        assigned.get(stripeId(id)).add(group);
        recovering.add(id);
        groups.put(id, apply);
    }

    synchronized java.util.concurrent.CompletableFuture<Void> unregister(GroupId id) {
        CommittedApply removed = groups.remove(id);
        recovering.remove(id);
        if (removed != null) {
            assigned.get(stripeId(id)).removeIf(group -> group.groupId().equals(id));
            return removed.stopAndDrain();
        }
        return java.util.concurrent.CompletableFuture.completedFuture(null);
    }

    CommittedApply require(GroupId id) {
        CommittedApply group = groups.get(id);
        if (group == null) {
            throw new IllegalArgumentException("UNKNOWN_GROUP: " + id);
        }
        return group;
    }

    CommittedApply active(GroupId id) {
        if (recovering.contains(id)) {
            throw new IllegalArgumentException("Group recovery incomplete: " + id);
        }
        return require(id);
    }

    boolean recovering(GroupId id) {
        return recovering.contains(id);
    }

    synchronized void restored(GroupId id) {
        recovering.remove(id);
    }

    void stop() {
        groups.values().forEach(CommittedApply::stop);
    }

    int stripeId(GroupId id) {
        return Math.floorMod(id.hashCode(), assigned.size());
    }
}
