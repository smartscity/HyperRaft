package io.hyperraft.tools.concurrent.mailbox;

import java.util.Objects;

/**
 * Defines the shared construction entry point for bounded batch mailboxes.
 *
 * <p>Implementations provide the queue mechanism. Owners retain the returned
 * mailbox and supply consumer threads from their managed execution resources.
 */
public abstract class BatchMailboxFactory {
    /**
     * Create an independently owned mailbox from the supplied bounds.
     * @param specification the owner and capacity policy
     * @param <T> the published work type
     * @return a new mailbox with no dedicated thread
     */
    public final <T> BatchMailbox<T> create(MailboxSpec specification) {
        return createMailbox(Objects.requireNonNull(specification, "specification"));
    }

    protected abstract <T> BatchMailbox<T> createMailbox(MailboxSpec specification);
}
