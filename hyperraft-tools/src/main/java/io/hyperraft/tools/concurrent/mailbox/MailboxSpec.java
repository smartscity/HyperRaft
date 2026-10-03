package io.hyperraft.tools.concurrent.mailbox;

import java.util.Objects;

/**
 * Defines the owner name, logical capacity, and drain budget of a batch mailbox.
 *
 * <p>The implementation may round its backing storage size, but must preserve
 * the specified admission capacity. A drain never handles more than the budget.
 */
public record MailboxSpec(String name, int capacity, int maxBatchSize) {
    public MailboxSpec {
        Objects.requireNonNull(name, "name");
        if (name.isBlank() || capacity < 1 || capacity > (1 << 30) || maxBatchSize < 1) {
            throw new IllegalArgumentException("invalid mailbox specification");
        }
    }
}
