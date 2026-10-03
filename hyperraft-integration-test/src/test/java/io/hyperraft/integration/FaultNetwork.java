package io.hyperraft.integration;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;
import io.hyperraft.transport.peer.MessageType;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/** Test-only owner of deterministic peer delivery rules and bounded delayed delivery. */
final class FaultNetwork implements AutoCloseable {
    static final int MAX_DELAYED = 256;

    record Envelope(NodeId source, NodeId target, PeerMessage message) {}

    private record Link(NodeId first, NodeId second, GroupId group) {
        boolean matches(NodeId source, NodeId target, GroupId messageGroup) {
            return (group == null || group.equals(messageGroup))
                    && ((first.equals(source) && second.equals(target))
                    || (first.equals(target) && second.equals(source)));
        }
    }

    private record Delayed(PeerTransport delegate, Endpoint target, PeerMessage message) {}

    private final Map<Endpoint, NodeId> destinations = new HashMap<>();
    private final Set<Link> partitions = new HashSet<>();
    private final ArrayDeque<Delayed> delayed = new ArrayDeque<>();
    private Predicate<Envelope> drop = envelope -> false;
    private Predicate<Envelope> delay = envelope -> false;
    private Predicate<Envelope> duplicate = envelope -> false;
    private Predicate<Envelope> backpressure = envelope -> false;
    private Predicate<Envelope> mutate = envelope -> false;
    private UnaryOperator<PeerMessage> mutation = UnaryOperator.identity();
    private long droppedCount;
    private long duplicatedCount;
    private final Map<MessageType, Long> duplicateDeliveries = new EnumMap<>(MessageType.class);
    private long releasedCount;
    private long backpressuredCount;
    private long mutatedCount;
    private boolean closed;

    synchronized void register(NodeId node, Endpoint endpoint) {
        ensureOpen();
        destinations.put(endpoint, node);
    }

    synchronized void partition(NodeId first, NodeId second) {
        partition(null, first, second);
    }

    synchronized void partition(GroupId group, NodeId first, NodeId second) {
        ensureOpen();
        if (first.equals(second)) {
            throw new IllegalArgumentException("self partition");
        }
        partitions.add(new Link(first, second, group));
    }

    synchronized void heal() {
        ensureOpen();
        partitions.clear();
    }

    synchronized void drop(Predicate<Envelope> rule) {
        ensureOpen();
        drop = Objects.requireNonNull(rule);
    }

    synchronized void delay(Predicate<Envelope> rule) {
        ensureOpen();
        delay = Objects.requireNonNull(rule);
    }

    synchronized void duplicate(Predicate<Envelope> rule) {
        ensureOpen();
        duplicate = Objects.requireNonNull(rule);
    }

    synchronized void backpressure(Predicate<Envelope> rule) {
        ensureOpen();
        backpressure = Objects.requireNonNull(rule);
    }

    synchronized void mutate(Predicate<Envelope> rule, UnaryOperator<PeerMessage> change) {
        ensureOpen();
        mutate = Objects.requireNonNull(rule);
        mutation = Objects.requireNonNull(change);
    }

    synchronized void clearRules() {
        ensureOpen();
        drop = envelope -> false;
        delay = envelope -> false;
        duplicate = envelope -> false;
        backpressure = envelope -> false;
        mutate = envelope -> false;
        mutation = UnaryOperator.identity();
    }

    synchronized void reset() {
        clearRules();
        partitions.clear();
        delayed.clear();
        droppedCount = 0;
        duplicatedCount = 0;
        releasedCount = 0;
        backpressuredCount = 0;
        mutatedCount = 0;
        duplicateDeliveries.clear();
    }

    synchronized boolean partitioned(NodeId source, NodeId target, GroupId group) {
        return partitions.stream().anyMatch(link -> link.matches(source, target, group));
    }

    CompletionStage<Void> send(
            PeerTransport delegate, Endpoint target, PeerMessage message) {
        int copies;
        PeerMessage delivered;
        synchronized (this) {
            ensureOpen();
            NodeId targetNode = destinations.get(target);
            if (targetNode == null) {
                throw new IllegalArgumentException("unregistered fault destination: " + target);
            }
            Envelope envelope = new Envelope(message.sourceNodeId(), targetNode, message);
            if (partitioned(envelope.source(), envelope.target(), message.groupId())
                    || drop.test(envelope)) {
                droppedCount++;
                return CompletableFuture.completedFuture(null);
            }
            if (backpressure.test(envelope)) {
                backpressuredCount++;
                return CompletableFuture.failedFuture(
                        new IllegalStateException("injected peer backpressure"));
            }
            if (delay.test(envelope)) {
                if (delayed.size() == MAX_DELAYED) {
                    return CompletableFuture.failedFuture(
                            new IllegalStateException("fault delayed queue full"));
                }
                delayed.addLast(new Delayed(delegate, target, message));
                return CompletableFuture.completedFuture(null);
            }
            copies = duplicate.test(envelope) ? 2 : 1;
            delivered = mutate.test(envelope) ? mutation.apply(message) : message;
            if (delivered != message) {
                mutatedCount++;
            }
            if (copies == 2) {
                duplicatedCount++;
            }
        }
        CompletionStage<Void> sent = delegate.send(target, delivered);
        if (copies == 2) {
            CompletionStage<Void> first = sent;
            sent = first.thenCompose(ignored -> {
                CompletionStage<Void> duplicateDelivery = delegate.send(target, delivered);
                synchronized (this) {
                    duplicateDeliveries.merge(message.type(), 1L, Long::sum);
                }
                return duplicateDelivery;
            });
        }
        return sent;
    }

    void releaseDelayed() {
        List<Delayed> batch;
        synchronized (this) {
            ensureOpen();
            batch = new ArrayList<>(delayed);
            delayed.clear();
            releasedCount += batch.size();
        }
        for (Delayed delivery : batch) {
            try {
                delivery.delegate().send(delivery.target(), delivery.message())
                        .toCompletableFuture()
                        .get(Duration.ofSeconds(5).toMillis(), TimeUnit.MILLISECONDS);
            } catch (Exception failure) {
                throw new AssertionError("delayed fault delivery failed", failure);
            }
        }
    }

    synchronized int delayedCount() {
        return delayed.size();
    }

    synchronized long droppedCount() {
        return droppedCount;
    }

    synchronized long duplicatedCount() {
        return duplicatedCount;
    }

    synchronized long duplicateDeliveries(MessageType type) {
        return duplicateDeliveries.getOrDefault(type, 0L);
    }

    synchronized long releasedCount() {
        return releasedCount;
    }

    synchronized long backpressuredCount() {
        return backpressuredCount;
    }

    synchronized long mutatedCount() {
        return mutatedCount;
    }

    synchronized String describe() {
        return "partitions=" + partitions + ", delayed=" + delayed.size()
                + ", dropped=" + droppedCount + ", duplicated=" + duplicatedCount
                + ", released=" + releasedCount + ", backpressured=" + backpressuredCount
                + ", mutated=" + mutatedCount;
    }

    @Override
    public synchronized void close() {
        closed = true;
        partitions.clear();
        delayed.clear();
        destinations.clear();
        drop = envelope -> false;
        delay = envelope -> false;
        duplicate = envelope -> false;
        backpressure = envelope -> false;
        mutate = envelope -> false;
        mutation = UnaryOperator.identity();
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("fault network closed");
        }
    }
}
