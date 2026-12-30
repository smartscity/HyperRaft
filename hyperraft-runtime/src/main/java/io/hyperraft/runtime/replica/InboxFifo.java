package io.hyperraft.runtime.replica;

import io.hyperraft.tools.concurrent.mailbox.BatchMailbox;
import io.hyperraft.tools.concurrent.mailbox.DisruptorMailboxFactory;
import io.hyperraft.tools.concurrent.mailbox.MailboxSpec;
import java.util.function.Consumer;

/**
 * Typed FIFO confined to the inbox monitor. Retained append
 * byte and item credits belong to AppendMailbox even after a poll.
 */
interface InboxFifo<E> {
    boolean offer(E item);

    E poll();

    static <E> InboxFifo<E> appendLane(int capacity, boolean confined) {
        return confined ? new InboxLane<>(capacity, true) : new Ring<>(capacity);
    }

    /**
     * Adapts the normal caller-driven ring to single-item lookahead. There
     * is one consumer and the slot is released before assignment here.
     */
    final class Ring<E> implements InboxFifo<E>, Consumer<E> {
        private final BatchMailbox<E> mailbox;
        private E next;

        Ring(int capacity) {
            mailbox = DisruptorMailboxFactory.INSTANCE.create(
                    new MailboxSpec("replica-appends", capacity, 1));
        }

        @Override
        public boolean offer(E item) {
            return mailbox.tryPublish(item);
        }

        @Override
        public E poll() {
            mailbox.drain(this);
            E result = next;
            next = null;
            return result;
        }

        @Override
        public void accept(E item) {
            next = item;
        }
    }
}
