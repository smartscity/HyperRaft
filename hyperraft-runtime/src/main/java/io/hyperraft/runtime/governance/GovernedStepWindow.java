package io.hyperraft.runtime.governance;

import io.hyperraft.core.governance.AdminStepFailure;
import io.hyperraft.core.governance.AdminStepIntent;
import io.hyperraft.core.governance.AdminStepTicket;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.UUID;

/**
 * Owns a bounded sequence window and irreversible retirement prefix.
 *
 * <p>Only the existing serial lifecycle owner calls this object. Compaction may
 * discard settled history but cannot discard an unresolved hole or permit an
 * old ticket again. The most recent slot remains queryable until another step
 * needs its capacity; no timer, persistence or asynchronous callback lives here.
 */
public final class GovernedStepWindow {
    private final UUID authority;
    private final ClusterId cluster;
    private final NodeId node;
    private final UUID incarnation;
    private final int capacity;
    private final LinkedHashMap<Long, GovernedStepSlot> slots = new LinkedHashMap<>();
    private long issuedThrough;
    private long retiredThrough;

    public GovernedStepWindow(UUID authority, ClusterId cluster, NodeId node,
                              UUID incarnation, int capacity) {
        this.authority = Objects.requireNonNull(authority);
        this.cluster = Objects.requireNonNull(cluster);
        this.node = Objects.requireNonNull(node);
        this.incarnation = Objects.requireNonNull(incarnation);
        if (capacity < 1 || capacity > 1024) {
            throw new IllegalArgumentException("step window capacity must be in 1..1024");
        }
        this.capacity = capacity;
    }

    /**
     * Reserves only after the caller checked actual versions on this owner.
     */
    public GovernedStepSlot prepare(AdminStepIntent intent, long now, long budgetNanos) {
        expire(now);
        var retained = matching(intent);
        if (retained != null) {
            return retained;
        }
        if (blocked(intent.groupId())) {
            throw failure(AdminStepFailure.Reason.STEP_BUSY);
        }
        compact();
        if (slots.size() >= capacity || issuedThrough == Long.MAX_VALUE) {
            throw failure(AdminStepFailure.Reason.BACKPRESSURE);
        }
        long next = issuedThrough + 1;
        var slot = new GovernedStepSlot(intent, AdminStepTicket.issued(intent, next), now, budgetNanos);
        slots.put(next, slot);
        issuedThrough = next;
        return slot;
    }

    /**
     * Finds only exact retained input without allocating or extending a reservation.
     */
    public GovernedStepSlot matching(AdminStepIntent intent) {
        identity(intent.authorityId(), intent.clusterId(), intent.issuerNodeId(), intent.issuerIncarnation());
        for (var slot : slots.values()) {
            if (slot.intent().stepId().equals(intent.stepId())) {
                if (!slot.intent().equals(intent)) {
                    throw failure(AdminStepFailure.Reason.INVALID_TICKET);
                }
                return slot;
            }
        }
        return null;
    }

    /**
     * Locates exact retained history; a compacted sequence is never recreated.
     */
    public GovernedStepSlot require(AdminStepTicket ticket) {
        identity(ticket.authorityId(), ticket.clusterId(), ticket.issuerNodeId(), ticket.issuerIncarnation());
        if (ticket.issuerSequence() <= retiredThrough) {
            throw failure(AdminStepFailure.Reason.STEP_RETIRED);
        }
        var slot = slots.get(ticket.issuerSequence());
        if (slot == null || !slot.ticket().equals(ticket)) {
            throw failure(AdminStepFailure.Reason.INVALID_TICKET);
        }
        return slot;
    }

    public void validateIdentity(AdminStepTicket ticket) {
        identity(ticket.authorityId(), ticket.clusterId(), ticket.issuerNodeId(), ticket.issuerIncarnation());
    }

    /**
     * Returns the next eligible prepared-step expiry without changing effect state.
     */
    public long nextDeadlineNanos() {
        long next = Long.MAX_VALUE;
        for (GovernedStepSlot slot : slots.values()) {
            next = Math.min(next, slot.nextDeadlineNanos());
        }
        return next;
    }

    public void expire(long now) {
        slots.values().forEach(slot -> slot.expire(now));
    }

    public boolean blocked(GroupId group) {
        return blocking(group) != null;
    }

    public GovernedStepSlot blocking(GroupId group) {
        return slots.values().stream().filter(
                slot -> slot.ticket().groupId().equals(group) && slot.blocksNewStep()).findFirst().orElse(null);
    }

    public long retiredThrough() {
        return retiredThrough;
    }

    private void compact() {
        var iterator = slots.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.getValue().blocksNewStep()) {
                break;
            }
            retiredThrough = entry.getKey();
            iterator.remove();
        }
    }

    private void identity(UUID suppliedAuthority, ClusterId suppliedCluster, NodeId suppliedNode,
                          UUID suppliedIncarnation) {
        if (!authority.equals(suppliedAuthority)) {
            throw failure(AdminStepFailure.Reason.AUTHORITY_MISMATCH);
        }
        if (!cluster.equals(suppliedCluster) || !node.equals(suppliedNode)) {
            throw failure(AdminStepFailure.Reason.INVALID_TICKET);
        }
        if (!incarnation.equals(suppliedIncarnation)) {
            throw failure(AdminStepFailure.Reason.INSTANCE_CHANGED);
        }
    }

    private static AdminStepFailure failure(AdminStepFailure.Reason reason) {
        return new AdminStepFailure(reason);
    }
}
