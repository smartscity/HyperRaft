package io.hyperraft.tools.concurrent.mailbox;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Creates Disruptor mailboxes using multi-producer sequencing and caller-driven polling.
 *
 * <p>All framework Disruptor construction is confined to this adapter. A mailbox
 * retains its exact logical capacity even when ring storage is rounded upward.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class DisruptorMailboxFactory extends BatchMailboxFactory {
    public static final DisruptorMailboxFactory INSTANCE = new DisruptorMailboxFactory();

    @Override
    protected <T> BatchMailbox<T> createMailbox(MailboxSpec specification) {
        return new DisruptorMailbox<>(specification);
    }
}
