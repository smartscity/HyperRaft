package io.hyperraft.benchmark;

import io.hyperraft.benchmark.account.AccountCodec;
import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.core.command.Command;
import io.hyperraft.transport.codec.CommandCodec;
import java.util.Arrays;

/**
 * Pads normal benchmark requests without changing account business semantics.
 *
 * <p>The immutable decorator is shared by native replicas. Exact length and zero
 * padding are checked on every decode; the original 29-byte format is unchanged.
 */
final class AccountPayloadCodec implements CommandCodec {
    private final AccountCodec delegate = new AccountCodec();
    private final int bytes;

    AccountPayloadCodec(int bytes) {
        if (bytes < 29 || bytes > 32768) {
            throw new IllegalArgumentException("normal account payload must be 29..32768 bytes");
        }
        this.bytes = bytes;
    }

    @Override
    public byte[] encode(Command<?> command) {
        if (!(command instanceof Request)) {
            throw new IllegalArgumentException("matrix only accepts normal requests");
        }
        return Arrays.copyOf(delegate.encode(command), bytes);
    }

    @Override
    public Command<?> decode(byte[] encoded) {
        if (encoded.length != bytes) {
            throw new IllegalArgumentException("matrix payload length");
        }
        for (int i = 29; i < bytes; i++) {
            if (encoded[i] != 0) {
                throw new IllegalArgumentException("nonzero matrix padding");
            }
        }
        var command = delegate.decode(Arrays.copyOf(encoded, 29));
        if (!(command instanceof Request)) {
            throw new IllegalArgumentException("matrix command kind");
        }
        return command;
    }

    @Override
    public <R> byte[] encodeResult(Command<R> command, R result) {
        return delegate.encodeResult(command, result);
    }

    @Override
    public <R> R decodeResult(Command<R> command, byte[] encoded) {
        return delegate.decodeResult(command, encoded);
    }
}
