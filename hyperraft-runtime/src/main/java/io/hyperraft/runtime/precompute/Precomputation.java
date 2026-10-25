package io.hyperraft.runtime.precompute;

import io.hyperraft.core.command.Command;
import java.util.List;

/**
 * Application strategy for isolated, ordered computation of one result log.
 *
 * <p>{@link #snapshot()} runs on the owning Group's State stripe and must return
 * immutable or detached committed state. {@link #prepare(Object, List)} runs on
 * the caller-owned business worker, must copy on write, and must not publish
 * state or external effects. Later requests see earlier changes in that copy.
 *
 * <p>The returned command contains deterministic version checks, merged changes,
 * request identities, individual results and durable business facts. Its normal
 * StateMachine apply installs results on every replica without rerunning business
 * calculation. Snapshot/restore and idempotency remain application-owned.
 */
public interface Precomputation<C, S, R> {
    S snapshot();

    Command<List<R>> prepare(S snapshot, List<C> requests);

    /**
     * Conservative retained request size, used for ingress byte admission.
     */
    int requestBytes(C request);
}
