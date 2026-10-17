package io.hyperraft.client;

/**
 * Controls only provably unaccepted routing attempts; ambiguous offered writes never retry.
 */
public enum WriteRetryPolicy {
    BOOTSTRAP,
    NONE
}
