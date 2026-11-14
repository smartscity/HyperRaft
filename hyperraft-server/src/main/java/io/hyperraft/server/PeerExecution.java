package io.hyperraft.server;

import io.hyperraft.runtime.replica.ReplicaDispatcher;
import io.hyperraft.transport.peer.DrivenPeerTransport;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerTransport;
import java.util.concurrent.ExecutorService;

/**
 * Owns the selected endpoint execution lifetime without owning Raft state.
 *
 * <p>Both strategies use the existing node resources. Closing stops admission;
 * resource release also requires actual execution exit, not task cancellation.
 */
interface PeerExecution extends AutoCloseable {
    /**
     * Selects the additive driven capability while retaining legacy providers.
     */
    static PeerExecution create(PeerTransport transport, ReplicaDispatcher dispatcher,
                                Runnable retireFailedReplicas) {
        return transport instanceof DrivenPeerTransport driven
                ? new ProtocolShard(driven, dispatcher, retireFailedReplicas)
                : new IndependentPeerExecution(transport, dispatcher, retireFailedReplicas);
    }

    /**
     * Starts the endpoint after its Replica storage lifetimes have started.
     */
    void start(PeerInbound inbound, ExecutorService resources);

    /**
     * Reports whether this lifetime still admits and advances peer work.
     */
    boolean running();

    /**
     * Proves execution exit and successful transport close before resource release.
     */
    boolean terminated();

    /**
     * Identifies a caller that must never join its own protocol execution.
     */
    boolean onOwnerThread();

    /**
     * Quiesces execution and closes transport only after its caller has exited.
     */
    @Override
    void close();
}
