package io.hyperraft.server.query;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.query.ReadConsistency;

/**
 * Snapshot of one admitted Query in the Server's bounded process list.
 */
public record QueryProcessView(GroupId groupId, long requestId,
                               ReadConsistency consistency, String stage,
                               String queryType, long elapsedNanos) { }
