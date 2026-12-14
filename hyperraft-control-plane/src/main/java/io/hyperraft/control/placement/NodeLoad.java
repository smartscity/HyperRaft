package io.hyperraft.control.placement;

/**
 * Replica counts by consensus role on one Node.
 */
public record NodeLoad(long voters, long learners) {
    public NodeLoad {
        if (voters < 0 || learners < 0 || voters > Long.MAX_VALUE - learners) {
            throw new IllegalArgumentException("invalid Node replica counts");
        }
    }

    /**
     * Accounts for one more observed Voter without mutating the inventory sample.
     */
    public NodeLoad withVoter() {
        return new NodeLoad(Math.incrementExact(voters), learners);
    }

    /**
     * Accounts for one more observed Learner in the same snapshot.
     */
    public NodeLoad withLearner() {
        return new NodeLoad(voters, Math.incrementExact(learners));
    }

    public long total() {
        return voters + learners;
    }
}
