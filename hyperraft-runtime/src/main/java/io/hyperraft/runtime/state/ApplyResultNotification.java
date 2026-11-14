package io.hyperraft.runtime.state;

/**
 * Remembers a local completion publication across subscription races.
 *
 * <p>The sole subscriber is an infrastructure mailbox signal, never a client
 * continuation. Closing detaches that signal without cancelling business Apply.
 * Remembering publication for late subscription is separate from mailbox
 * coalescing: later publications signal again until this notification is closed.
 */
final class ApplyResultNotification {
    /**
     * Initializes this local signal type during owner assembly without subscribing or publishing.
     */
    static void initialize() {
        // Invocation initializes the class before the first accepted write.
    }

    private Runnable signal;
    private boolean published;
    private boolean closed;

    synchronized void subscribe(Runnable value) {
        if (closed) {
            return;
        }
        if (signal != null) {
            throw new IllegalStateException("write completion already subscribed");
        }
        signal = java.util.Objects.requireNonNull(value, "signal");
        if (published) {
            signal.run();
        }
    }

    synchronized void publish() {
        if (!closed) {
            published = true;
            if (signal != null) {
                signal.run();
            }
        }
    }

    synchronized boolean published() {
        return published;
    }

    synchronized void close() {
        closed = true;
        signal = null;
    }
}
