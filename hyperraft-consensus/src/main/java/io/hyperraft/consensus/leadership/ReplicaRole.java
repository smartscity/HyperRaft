package io.hyperraft.consensus.leadership;

/**
 * Election participation of a local Replica, independent of membership and lifecycle.
 */
public enum ReplicaRole {
    FOLLOWER,
    CANDIDATE,
    LEADER
}
