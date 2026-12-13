package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import java.time.Duration;
import java.util.HashSet;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

/**
 * Limits unresolved data publications while the previous tail is in flight.
 *
 * <p>Only the dispatcher acquires a credit, once after a successful local
 * append without quorum. A matching ACK can start a shared publication.
 * Control work or expiration releases the next batch without that ACK.
 * Duplicate replies cannot extend the deadline. No timer or thread is owned.
 */
class PublicationCredit {
    private final long limitNanos;
    private Long acquiredAt;

    static PublicationCredit select(Duration heartbeat, boolean adaptive, NodeId local,
                                    Supplier<GroupMembership> membership) {
        return adaptive ? new Adaptive(heartbeat, local, membership) : new PublicationCredit(heartbeat);
    }

    PublicationCredit(Duration heartbeat) {
        limitNanos = Math.min(heartbeat.toNanos(), Duration.ofMillis(64).toNanos());
    }

    /**
     * The fixed comparison path retains the original tracked-window test.
     */
    boolean transmitting(LeaderReplicationSession session, long term, long tail) {
        return session.transmitting(tail);
    }

    void offered(LeaderReplicationSession.Request request, CompletionStage<Void> stage) {
        // The fixed path does not depend on a transport completion.
    }

    long budgetNanos() {
        return limitNanos;
    }

    void acquire(long now) {
        if (acquiredAt == null) {
            acquiredAt = now;
        }
    }

    boolean occupied(long now) {
        if (acquiredAt != null && now - acquiredAt >= budgetNanos()) {
            release();
            expired();
        }
        return acquiredAt != null;
    }

    /**
     * A qualified prefix always releases admission, even for a partial match
     * or an ACK collected after the waiting budget.
     */
    void qualified(long candidate, long now) {
        if (occupied(now)) {
            sample(candidate, now - acquiredAt);
            release();
        }
    }

    void sample(long candidate, long elapsed) {
        // Fixed waits do not learn from replies.
    }

    void expired() {
        // Expiry has no effect on the next fixed wait.
    }

    void release() {
        acquiredAt = null;
    }

    void reset() {
        release();
    }

    /**
     * Dispatcher-only pacing strategy. An assessment is valid until the
     * effective membership, leadership epoch, tail or peer windows change.
     * Idle turns do not allocate voter sets or scan the windows again.
     */
    private static final class Adaptive extends PublicationCredit {
        private final NodeId local;
        private final Supplier<GroupMembership> membership;
        private final AckWaitBudget budget;
        private Assessment assessed;

        private Adaptive(Duration heartbeat, NodeId local, Supplier<GroupMembership> membership) {
            super(heartbeat);
            this.local = local;
            this.membership = membership;
            budget = new AckWaitBudget(super.budgetNanos());
        }

        @Override
        void offered(LeaderReplicationSession.Request request, CompletionStage<Void> stage) {
            request.observeOffer(stage);
        }

        @Override
        boolean transmitting(LeaderReplicationSession session, long term, long tail) {
            var effective = membership.get();
            if (assessed != null && (assessed.term() != term || !assessed.membership().equals(effective))) {
                reset();
            }
            if (assessed == null || !assessed.possible()
                    || assessed.tail() != tail || assessed.revision() != session.revision()) {
                assessed = new Assessment(effective, term, tail, session.revision(),
                        possible(session, effective, term, tail));
            }
            return assessed.possible();
        }

        /**
         * Local transport success is a scheduling hint only. The independent
         * commit algorithm still requires validated durable acknowledgements.
         */
        private boolean possible(LeaderReplicationSession session, GroupMembership effective,
                                 long term, long tail) {
            var voters = effective.configuration().voters();
            if (!voters.contains(local)) {
                return false;
            }
            var matched = new HashSet<NodeId>();
            matched.add(local);
            for (var peer : voters) {
                var progress = session.progress(peer);
                if (progress != null && progress.matchIndex() >= tail) {
                    matched.add(peer);
                }
            }
            if (effective.hasQuorum(matched)) {
                return false;
            }
            for (var peer : voters) {
                if (!matched.contains(peer) && session.offeredThrough(peer, term, tail)) {
                    matched.add(peer);
                }
            }
            return effective.hasQuorum(matched);
        }

        @Override
        long budgetNanos() {
            return budget.nanos();
        }

        @Override
        void sample(long candidate, long elapsed) {
            if (assessed != null && assessed.possible() && candidate == assessed.tail() && elapsed >= 0) {
                budget.observe(elapsed);
            }
        }

        @Override
        void expired() {
            budget.reset();
        }

        @Override
        void reset() {
            super.reset();
            assessed = null;
            budget.reset();
        }

        private record Assessment(GroupMembership membership, long term, long tail, long revision,
                                  boolean possible) {}
    }
}
