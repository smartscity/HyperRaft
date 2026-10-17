package io.hyperraft.transport.codec.sbe.example;

import io.hyperraft.core.command.Command;
import io.hyperraft.core.query.Query;

/**
 * Shared example business messages used unchanged by record and SBE acceptance.
 */
public final class AccountMessages {
    private AccountMessages() {}

    /**
     * Adds an amount and returns the new account state.
     */
    public record Credit(long amount, String memo) implements Command<Receipt> {}

    /**
     * Reads account state using the caller's existing read consistency selection.
     */
    public record Balance() implements Query<Receipt> {}

    /**
     * Exercises bounded binary query and result values.
     */
    public record Echo(byte[] body) implements Query<byte[]> {}

    /**
     * Carries a direct business result independent of transport implementation.
     */
    public record Receipt(long balance, String memo) {}
}
