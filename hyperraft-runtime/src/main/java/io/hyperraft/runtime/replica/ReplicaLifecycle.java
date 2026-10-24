package io.hyperraft.runtime.replica;

/**
 * Lifecycle is independent of Raft role. A failed leader cannot accept new
 * work.
 */
final class ReplicaLifecycle {
    private enum Status {
        NEW, RUNNING, FAILED, STOPPED
    }

    private record State(Status status, Throwable cause) {
    }

    private volatile State state = new State(Status.NEW, null);

    void start() {
        requireNew();
        state = new State(Status.RUNNING, null);
    }

    void requireNew() {
        if (state.status() != Status.NEW) {
            throw new IllegalStateException("a replica lifetime cannot restart; assemble a new instance");
        }
    }

    void fail(Throwable cause) {
        state = new State(Status.FAILED, cause);
    }

    void stop() {
        state = new State(Status.STOPPED, state.cause());
    }

    boolean running() {
        return state.status() == Status.RUNNING;
    }

    String failure() {
        Throwable cause = state.cause();
        return cause == null ? null : "replica operation failed: " + cause;
    }
}
