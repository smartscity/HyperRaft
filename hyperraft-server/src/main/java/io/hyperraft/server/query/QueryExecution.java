package io.hyperraft.server.query;

import java.util.concurrent.Callable;
import io.hyperraft.transport.rpc.QueryStatus;

/**
 * Owns the execution lease and cancellation handshake with the State stripe
 * thread.
 */
final class QueryExecution {
    enum Stage {
        QUEUED, EXECUTING, ENCODING, INTERRUPT_REQUESTED
    }

    private volatile Stage stage = Stage.QUEUED;
    private volatile String queryType = "undecoded";
    private Thread thread;

    byte[] run(Callable<byte[]> invocation) throws Exception {
        synchronized (this) {
            checkCancelled();
            thread = Thread.currentThread();
            stage = Stage.EXECUTING;
        }
        try {
            return invocation.call();
        } finally {
            synchronized (this) {
                thread = null;
                if (stage == Stage.INTERRUPT_REQUESTED) {
                    Thread.interrupted();
                }
            }
        }
    }

    synchronized void cancel() {
        stage = Stage.INTERRUPT_REQUESTED;
        if (thread != null) {
            thread.interrupt();
        }
    }

    synchronized void encoding() {
        checkCancelled();
        stage = Stage.ENCODING;
    }

    synchronized void checkCancelled() {
        if (stage == Stage.INTERRUPT_REQUESTED) {
            throw new QueryExecutionFailure(QueryStatus.TIMEOUT, null);
        }
    }

    void decoded(Class<?> type) {
        queryType = type.getName();
    }

    synchronized boolean running() {
        return thread != null;
    }

    String stage() {
        return stage.name();
    }

    String queryType() {
        return queryType;
    }
}
