package io.hyperraft.core.state;

import io.hyperraft.core.identity.GroupId;

/**
 * Creates one independent StateMachine instance per hosted Group.
 */
@FunctionalInterface
public interface StateMachineFactory {
    StateMachine create(GroupId groupId);
}
