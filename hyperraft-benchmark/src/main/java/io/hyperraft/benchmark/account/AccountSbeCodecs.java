package io.hyperraft.benchmark.account;

import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import io.hyperraft.benchmark.account.AccountModel.Status;
import io.hyperraft.benchmark.account.sbe.generated.AccountRequestDecoder;
import io.hyperraft.benchmark.account.sbe.generated.AccountRequestEncoder;
import io.hyperraft.benchmark.account.sbe.generated.AccountResultDecoder;
import io.hyperraft.benchmark.account.sbe.generated.AccountResultEncoder;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.sbe.SbeCodecs;
import io.hyperraft.transport.codec.sbe.SbeDecoded;
import io.hyperraft.transport.codec.sbe.SbeMessageCodec;
import io.hyperraft.transport.codec.sbe.SbeMessageType;
import java.util.Objects;
import org.agrona.DirectBuffer;
import org.agrona.MutableDirectBuffer;

/**
 * Supplies generated SBE mappings for the existing normal account business contract.
 *
 * <p>Both engines use these identical immutable bindings. Generated mutable
 * flyweights are invocation-local. Precomputed batches and null results are not
 * part of this schema and fail explicitly instead of selecting another format.
 */
public final class AccountSbeCodecs {
    private AccountSbeCodecs() {
    }

    /**
     * Creates a thread-safe normal request/result strategy with caller-target support.
     */
    public static CommandCodec create() {
        return SbeCodecs.builder().command(new RequestMapping(), new ResultMapping()).build().commands();
    }

    private static final class RequestMapping implements SbeMessageCodec<Request> {
        @Override
        public Class<Request> javaType() {
            return Request.class;
        }

        @Override
        public SbeMessageType messageType() {
            return new SbeMessageType(AccountRequestEncoder.SCHEMA_ID, AccountRequestEncoder.TEMPLATE_ID,
                    AccountRequestEncoder.SCHEMA_VERSION, AccountRequestEncoder.BLOCK_LENGTH);
        }

        @Override
        public int encodedLength(Request value) {
            Objects.requireNonNull(value, "request");
            return AccountRequestEncoder.BLOCK_LENGTH;
        }

        @Override
        public void encode(Request value, MutableDirectBuffer target) {
            new AccountRequestEncoder().wrap(target, 0).requestId(value.id()).source(value.source())
                    .destination(value.destination()).amount(value.amount());
        }

        @Override
        public SbeDecoded<Request> decode(DirectBuffer source) {
            var decoder = new AccountRequestDecoder().wrap(source, 0,
                    AccountRequestDecoder.BLOCK_LENGTH, AccountRequestDecoder.SCHEMA_VERSION);
            return new SbeDecoded<>(new Request(decoder.requestId(), decoder.source(), decoder.destination(),
                    decoder.amount()), decoder.encodedLength());
        }
    }

    private static final class ResultMapping implements SbeMessageCodec<Result> {
        @Override
        public Class<Result> javaType() {
            return Result.class;
        }

        @Override
        public SbeMessageType messageType() {
            return new SbeMessageType(AccountResultEncoder.SCHEMA_ID, AccountResultEncoder.TEMPLATE_ID,
                    AccountResultEncoder.SCHEMA_VERSION, AccountResultEncoder.BLOCK_LENGTH);
        }

        @Override
        public int encodedLength(Result value) {
            Objects.requireNonNull(value, "result");
            Objects.requireNonNull(value.status(), "status");
            return AccountResultEncoder.BLOCK_LENGTH;
        }

        @Override
        public void encode(Result value, MutableDirectBuffer target) {
            new AccountResultEncoder().wrap(target, 0).requestId(value.id()).status((short) switch (value.status()) {
                        case SUCCESS -> 0;
                        case INSUFFICIENT_FUNDS -> 1;
                        case CONFLICT -> 2;
                        case CAPACITY -> 3;
                    })
                    .sourceBalance(value.sourceBalance()).destinationBalance(value.destinationBalance())
                    .entityVersion(value.entityVersion());
        }

        @Override
        public SbeDecoded<Result> decode(DirectBuffer source) {
            var decoder = new AccountResultDecoder().wrap(source, 0,
                    AccountResultDecoder.BLOCK_LENGTH, AccountResultDecoder.SCHEMA_VERSION);
            Status status = switch (decoder.status()) {
                case 0 -> Status.SUCCESS;
                case 1 -> Status.INSUFFICIENT_FUNDS;
                case 2 -> Status.CONFLICT;
                case 3 -> Status.CAPACITY;
                default -> throw new IllegalArgumentException("unknown account status");
            };
            return new SbeDecoded<>(new Result(decoder.requestId(), status,
                    decoder.sourceBalance(), decoder.destinationBalance(), decoder.entityVersion()),
                    decoder.encodedLength());
        }
    }
}
