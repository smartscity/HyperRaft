package io.hyperraft.runtime.replica;

/**
 * Scheduling result of one fully serialized replica turn.
 *
 * <p>Collecting a follower write counts as progress. If the rest of the
 * turn stayed quiet, the coordinated dispatcher may register for ingress
 * immediately. Other progress anywhere in the roster retains precedence.
 */
enum ReplicaTurn {
    IDLE,
    FOLLOWER_DRAINED,
    ACTIVE;

    static ReplicaTurn observed(boolean progress) {
        return progress ? ACTIVE : IDLE;
    }

    ReplicaTurn merge(ReplicaTurn next) {
        if (this == ACTIVE || next == ACTIVE) {
            return ACTIVE;
        }
        return this == IDLE ? next : this;
    }
}
