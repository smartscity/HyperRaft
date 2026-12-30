package io.hyperraft.runtime.replica;

import java.util.concurrent.locks.LockSupport;

/**
 * Owns one wake registration under the inbox admission monitor.
 *
 * <p>A partial local append is actionable on a follower. During a leader
 * storage barrier only a seal or pressure can make a reservation runnable.
 * Every peer and administrative arrival signals regardless of that choice.
 * The notification transfers neither queue ownership nor protocol authority.
 */
final class InboxWakeup {
    enum Interest {
        ANY_APPEND, RESERVATION
    }

    private Thread waitingDispatcher;
    private CompletionBatch events;
    private Interest interest;

    /**
     * Standalone polling uses the thread permit and the ordinary watchdog.
     */
    void poll() {
        events = null;
        interest = Interest.RESERVATION;
        waitingDispatcher = Thread.currentThread();
    }

    /**
     * The dispatcher publishes its shared event set before the final check.
     */
    void arm(CompletionBatch events, Interest interest) {
        this.events = events;
        this.interest = interest;
        waitingDispatcher = null;
    }

    void appended(AppendMailbox appends) {
        if (interest == Interest.ANY_APPEND
                || (interest == Interest.RESERVATION && appends.readyForReservation())) {
            signal();
        }
    }

    /**
     * The caller has published the work before sending this one-shot hint.
     */
    void signal() {
        if (events != null) {
            events.signal();
        } else if (waitingDispatcher != null) {
            LockSupport.unpark(waitingDispatcher);
        }
        clear();
    }

    void clear() {
        events = null;
        waitingDispatcher = null;
        interest = null;
    }
}
