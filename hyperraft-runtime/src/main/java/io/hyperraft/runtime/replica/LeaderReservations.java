package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.observability.WriteTimeline.Stage;
import io.hyperraft.observability.metric.AppendBytesObservation;
import io.hyperraft.runtime.failure.RuntimeFailure;
import java.util.List;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Dispatcher-owned lookahead behind a single storage mutation or pending ACK.
 *
 * <p>Retains one publication with one or two distinct batches. Bound requests
 * leave the inbox exactly once. The dispatcher owns their pending byte credits
 * until transfer to the submitter or terminal failure.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class LeaderReservations {
    enum Mode {
        SINGLE, MULTIPLE, PACED
    }

    private final AppendBytesObservation bytes;
    private final ReplicaWriteTimeline timeline;
    private final Mode mode;
    private LeaderPublication held;
    private AppendReplicationPlan offered;

    LeaderAppendBatch bind(List<ReplicaInbox.Append> requests, long previous, long term) {
        var batch = LeaderAppendBatch.reserve(requests, previous, term, bytes);
        timeline.record(Stage.RESERVED, batch.entries());
        return batch;
    }

    /**
     * Bind an atomic mailbox transfer outside the monitor. A binding failure
     * precedes storage admission, so this owner must settle both ranges.
     */
    LeaderPublication bindPair(AppendMailbox.Pair pair, long previous, long term) {
        LeaderAppendBatch first = null;
        LeaderAppendBatch second = null;
        try {
            first = bind(pair.first(), previous, term);
            second = bind(pair.second(), first.entries().getLast().index(), term);
            return LeaderPublication.pair(first, second);
        } catch (RuntimeException | Error failure) {
            if (first != null) {
                first.release().run();
            }
            if (second != null) {
                second.release().run();
            }
            pair.first().forEach(request -> request.result().completeExceptionally(failure));
            pair.second().forEach(request -> request.result().completeExceptionally(failure));
            throw failure;
        }
    }

    /**
     * The caller owns the pair. This operation must settle only the extra
     * admission on failure, even if binding an application ticket throws.
     */
    LeaderPublication extendPublication(LeaderPublication pair, LeaderAppendOpportunity opportunity) {
        var tail = pair.entries().getLast();
        if (!opportunity.available()) {
            return pair;
        }
        var extra = opportunity.inbox().takeSuffix(tail.term());
        if (extra.isEmpty()) {
            return pair;
        }
        LeaderAppendBatch suffix = null;
        try {
            suffix = bind(extra, tail.index(), tail.term());
            return pair.extend(suffix);
        } catch (RuntimeException | Error failure) {
            if (suffix != null) {
                suffix.release().run();
            }
            extra.forEach(request -> request.result().completeExceptionally(failure));
            throw failure;
        }
    }

    boolean occupied() {
        return held != null;
    }

    void hold(LeaderAppendBatch first) {
        if (occupied()) {
            throw new IllegalStateException("append reservation already held");
        }
        held = LeaderPublication.single(first);
    }

    /**
     * A single full batch can occupy a peer slot during the existing ACK
     * budget. Never poll for more slots or allocate a second reservation.
     */
    boolean canOfferWhilePaced() {
        return mode == Mode.PACED && held != null && held.second() == null && offered == null;
    }

    /**
     * Retain ownership until normal submission or stop, even after a send
     * failure. An empty plan still consumes this reservation's opportunity.
     */
    boolean offerWhilePaced(LeaderReplicationFlow replication) {
        try {
            offered = replication.offerWhilePaced(held.first().entries());
            return !offered.offers().isEmpty();
        } catch (RuntimeFailure failure) {
            throw new IllegalStateException("replicated append outcome is unknown", failure);
        }
    }

    /**
     * Only paced single reservations transfer receipt ownership to a tail
     * slot. Other reservation modes keep their original publication route.
     */
    boolean canAttachToTail() {
        return mode == Mode.PACED && held == null;
    }

    /**
     * Preserve a complete successor across an intervening peer turn. The
     * reservation owns the first batch already. Both suffixes transfer
     * together or remain queued. Never extend an offered predecessor.
     */
    boolean reserveWhole(LeaderAppendOpportunity opportunity) {
        if (!canOfferWhilePaced() || held.entries().size() != HotRefill.ENTRIES
                || !opportunity.available()) {
            return false;
        }
        var tail = held.entries().getLast();
        var pair = opportunity.inbox().takePair(tail.term());
        if (pair == null) {
            return false;
        }
        var extra = bindPair(pair, tail.index(), tail.term());
        try {
            held = LeaderPublication.pair(held.first(), extra.first()).extend(extra.second());
            return true;
        } catch (RuntimeException | Error failure) {
            extra.release();
            extra.fail(failure);
            throw failure;
        }
    }

    boolean canExtend() {
        return mode == Mode.MULTIPLE && held != null && held.second() == null;
    }

    /**
     * Recheck queued control work and the pinned term before taking a second
     * full batch. Admission failure leaves the inbox in charge of that batch.
     */
    boolean extend(LeaderAppendOpportunity opportunity) {
        if (!canExtend()) {
            return false;
        }
        var last = held.entries().getLast();
        var next = opportunity.adjacent(last.term(), held.entries().size());
        if (next.isEmpty()) {
            return false;
        }
        try {
            held = LeaderPublication.pair(held.first(), bind(next, last.index(), last.term()));
        } catch (RuntimeException | Error failure) {
            stop(failure);
            next.forEach(request -> request.result().completeExceptionally(failure));
            throw failure;
        }
        return true;
    }

    /**
     * A tail commit leaves the reserved prefix immutable and durable.
     * Early offers cannot grant a vote or transfer receipt ownership.
     */
    void offerDuringCommit(ReplicaStorage storage, LeaderReplicationFlow replication) {
        if (mode == Mode.SINGLE || !storage.persistingTailCommit()) {
            return;
        }
        try {
            if (offered == null) {
                offered = replication.prepareAppend(held.first().entries());
                replication.sendAppend(offered, held.continuation());
                if (mode == Mode.PACED && storage.attachToTail(held, timeline)) {
                    var submitted = held;
                    held = null;
                    offered = null;
                    timeline.record(Stage.SUBMITTED, submitted.entries());
                }
            } else if (held.second() != null) {
                replication.sendContinuation(offered, held.continuation());
            }
        } catch (RuntimeFailure failure) {
            // Another peer may already own the reservation.
            throw new IllegalStateException("replicated append outcome is unknown", failure);
        }
    }

    /**
     * Transfers ownership only after validating the exact durable predecessor.
     * A failed check leaves all credits attached until shutdown.
     */
    Handoff take(ReplicaStorage storage, LeaderWriteAdmission admission) {
        var first = held.entries().getFirst();
        if (admission.election().role() != ReplicaRole.LEADER
                || admission.election().currentTerm() != first.term()
                || storage.log().lastIndex() != first.index() - 1
                || (!storage.pipeline() && storage.log().commitIndex() != first.index() - 1)
                || (storage.pipeline() && admission.rejection() != null)) {
            throw new IllegalStateException("reserved append lost its prefix or admission");
        }
        var handoff = new Handoff(held, offered);
        held = null;
        offered = null;
        return handoff;
    }

    /**
     * The existing first flight can carry a late second batch only once
     * both batches belong to the accepted local operation. A retired flight
     * must fall back to ordinary durable catch-up.
     */
    record Handoff(LeaderPublication publication, AppendReplicationPlan offered) {
        void continueIfPaired(LeaderReplicationFlow replication, LeaderPublication submitted) {
            if (offered != null && publication.second() == null && submitted.second() != null) {
                try {
                    replication.sendContinuation(offered, submitted.continuation());
                } catch (RuntimeFailure failure) {
                    throw new IllegalStateException("replicated append outcome is unknown", failure);
                }
            }
        }
    }

    void stop(Throwable failure) {
        if (held != null) {
            var publication = held;
            held = null;
            offered = null;
            publication.release();
            publication.fail(failure);
        }
    }
}
