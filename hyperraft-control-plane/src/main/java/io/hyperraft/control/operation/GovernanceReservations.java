package io.hyperraft.control.operation;

import io.hyperraft.control.node.ControlMetadataFailure;
import io.hyperraft.control.security.ControlResource;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Owns the shared governance conflict domain across transient and durable workflows.
 *
 * <p>A Rebalance parent and its delegated transfer use the same owner id with
 * separate durable claims. Releasing either claim cannot release the other.
 * Publication and admission serialize under this monitor; Control file I/O
 * never runs on a Raft owner. Business write admission is outside this domain.
 */
public final class GovernanceReservations {
    public enum Layer { TRANSIENT, LEADERSHIP, REBALANCE }
    private static final int MAX_RESOURCES = 32_768;
    private final Map<ControlResource, Reservation> held = new HashMap<>();
    private boolean poisoned;

    public synchronized void checkAvailable(Set<ControlResource> resources, OperationId owner) {
        checkOpen();
        for (ControlResource resource : resources) {
            Reservation existing = held.get(resource);
            if (existing != null && !existing.owner().equals(owner)) {
                throw new ControlFailure(ControlFailure.Code.OPERATION_CONFLICT, existing.owner());
            }
        }
        long additional = resources.stream().filter(resource -> !held.containsKey(resource)).count();
        if (held.size() + additional > MAX_RESOURCES) {
            throw new ControlFailure(ControlFailure.Code.BACKPRESSURE);
        }
    }

    public synchronized void holdTransient(Set<ControlResource> resources, OperationId owner) {
        hold(resources, owner, Layer.TRANSIENT);
    }

    /**
     * Restores an authoritative journal's claim before any HTTP admission opens.
     */
    public synchronized void restore(Set<ControlResource> resources, OperationId owner, Layer layer) {
        durable(layer);
        hold(resources, owner, layer);
    }

    /**
     * Forces an accepted intent before exposing its durable reservation in memory.
     */
    public synchronized void admitDurable(Set<ControlResource> resources, OperationId owner,
                                          Layer layer, Runnable publication) {
        durable(layer);
        checkAvailable(resources, owner);
        publish(publication);
        hold(resources, owner, layer);
    }

    /**
     * Publishes a child only while the same owner has its authoritative parent claim.
     */
    public synchronized void admitDelegatedDurable(Set<ControlResource> resources, OperationId owner,
                                                   Layer parent, Layer child, Runnable publication) {
        durable(parent);
        durable(child);
        if (parent == child) {
            throw new IllegalArgumentException("delegation requires distinct durable layers");
        }
        requireClaim(resources, owner, parent);
        admitDurable(resources, owner, child, publication);
    }

    /**
     * Atomically publishes a sequential workflow's next guard before changing the shared view.
     *
     * <p>Existing child claims remain independently held. Moving to another
     * Group does not erase an unresolved child on the previous Group.
     */
    public synchronized void transitionDurable(Set<ControlResource> previous,
                                                Set<ControlResource> next, OperationId owner,
                                                Layer layer, Runnable publication) {
        durable(layer);
        if (!previous.isEmpty()) {
            requireClaim(previous, owner, layer);
        }
        checkAvailable(next, owner);
        publish(publication);
        previous.forEach(resource -> release(resource, owner, layer));
        if (!next.isEmpty()) {
            hold(next, owner, layer);
        }
    }

    public synchronized void requireClaim(Set<ControlResource> resources, OperationId owner, Layer layer) {
        checkOpen();
        for (var resource : resources) {
            var claim = held.get(resource);
            if (claim == null || !claim.owner().equals(owner) || !claim.layers().contains(layer)) {
                throw new ControlFailure(ControlFailure.Code.OPERATION_CONFLICT);
            }
        }
    }

    /**
     * Returns bounded claim owners for cross-journal retention under the same admission monitor.
     */
    public synchronized Set<OperationId> owners(Layer layer) {
        checkOpen();
        return held.values().stream().filter(value -> value.layers().contains(layer))
                .map(Reservation::owner).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /**
     * Forces proof and release together before removing only the specified claim.
     */
    public synchronized void releaseDurable(Set<ControlResource> resources, OperationId owner,
                                            Layer layer, Runnable publication) {
        durable(layer);
        checkOpen();
        for (ControlResource resource : resources) {
            Reservation reservation = held.get(resource);
            if (reservation == null || !reservation.owner().equals(owner)
                    || !reservation.layers().contains(layer)) {
                throw new IllegalStateException("durable governance claim is absent");
            }
        }
        publish(publication);
        for (ControlResource resource : resources) {
            release(resource, owner, layer);
        }
    }

    /**
     * Publishes an intermediate durable transition without weakening its reservation.
     */
    public synchronized void updateDurable(Set<ControlResource> resources, OperationId owner,
                                           Layer layer, Runnable publication) {
        durable(layer);
        checkOpen();
        for (ControlResource resource : resources) {
            Reservation reservation = held.get(resource);
            if (reservation == null || !reservation.owner().equals(owner)
                    || !reservation.layers().contains(layer)) {
                throw new IllegalStateException("durable governance claim is absent");
            }
        }
        publish(publication);
    }

    public synchronized boolean releaseTransient(ControlResource resource, OperationId owner) {
        return release(resource, owner, Layer.TRANSIENT);
    }

    public synchronized OperationId holder(ControlResource resource) {
        checkOpen();
        Reservation reservation = held.get(resource);
        return reservation == null ? null : reservation.owner();
    }

    private void hold(Set<ControlResource> resources, OperationId owner, Layer layer) {
        Objects.requireNonNull(owner);
        if (resources.isEmpty()) {
            throw new IllegalArgumentException("empty governance scope");
        }
        checkAvailable(resources, owner);
        for (ControlResource resource : resources) {
            Reservation previous = held.get(resource);
            var layers = previous == null ? EnumSet.noneOf(Layer.class)
                    : EnumSet.copyOf(previous.layers());
            layers.add(layer);
            held.put(resource, new Reservation(owner, Set.copyOf(layers)));
        }
    }

    private boolean release(ControlResource resource, OperationId owner, Layer layer) {
        Reservation reservation = held.get(resource);
        if (reservation == null || !reservation.owner().equals(owner)
                || !reservation.layers().contains(layer)) {
            return false;
        }
        var remaining = EnumSet.copyOf(reservation.layers());
        remaining.remove(layer);
        if (remaining.isEmpty()) {
            held.remove(resource);
        } else {
            held.put(resource, new Reservation(owner, Set.copyOf(remaining)));
        }
        return true;
    }

    private void publish(Runnable publication) {
        try {
            publication.run();
        } catch (ControlMetadataFailure ambiguous) {
            poisoned = true;
            throw ambiguous;
        }
    }

    /**
     * Closes every governance lane after an authoritative publication becomes uncertain.
     */
    public synchronized void failClosed() {
        poisoned = true;
    }

    private void checkOpen() {
        if (poisoned) {
            throw new ControlMetadataFailure("Governance requires verified journal recovery");
        }
    }

    private static void durable(Layer layer) {
        if (layer == null || layer == Layer.TRANSIENT) {
            throw new IllegalArgumentException("durable governance layer required");
        }
    }

    private record Reservation(OperationId owner, Set<Layer> layers) {}
}
