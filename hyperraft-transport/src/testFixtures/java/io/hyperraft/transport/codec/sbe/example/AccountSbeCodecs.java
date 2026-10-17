package io.hyperraft.transport.codec.sbe.example;

import io.hyperraft.transport.codec.sbe.SbeCodecs;
import io.hyperraft.transport.codec.sbe.SbeDecoded;
import io.hyperraft.transport.codec.sbe.SbeMessageCodec;
import io.hyperraft.transport.codec.sbe.SbeMessageType;
import io.hyperraft.transport.codec.sbe.example.AccountMessages.Balance;
import io.hyperraft.transport.codec.sbe.example.AccountMessages.Credit;
import io.hyperraft.transport.codec.sbe.example.AccountMessages.Echo;
import io.hyperraft.transport.codec.sbe.example.AccountMessages.Receipt;
import io.hyperraft.transport.codec.sbe.example.generated.*;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import org.agrona.DirectBuffer;
import org.agrona.MutableDirectBuffer;

/**
 * Executable example of application-owned schema mappings using generated SBE code.
 *
 * <p>Memo strings are non-null UTF-8. Receipt and binary results explicitly support
 * null. Variable lengths are checked before generated decoders allocate objects.
 */
public final class AccountSbeCodecs {
    private AccountSbeCodecs() {}

    /**
     * Creates independent immutable bindings suitable for Client or Server injection.
     */
    public static SbeCodecs create() {
        var receipt = receipt();
        return SbeCodecs.builder()
                .command(credit(), receipt)
                .query(balance(), receipt)
                .query(echo(), bytes())
                .build();
    }

    /**
     * Maps an account mutation using schema-defined primitive fields and UTF-8 data.
     */
    public static SbeMessageCodec<Credit> credit() {
        return mapping(Credit.class, type(CreditEncoder.TEMPLATE_ID, CreditEncoder.BLOCK_LENGTH),
                value -> CreditEncoder.BLOCK_LENGTH + 4 + utf8Length(value.memo()),
                (value, target) -> new CreditEncoder().wrap(target, 0)
                        .amount(value.amount()).memo(value.memo()),
                source -> {
                    variableLength(source, CreditDecoder.BLOCK_LENGTH);
                    var decoder = new CreditDecoder().wrap(source, 0,
                            CreditDecoder.BLOCK_LENGTH, CreditDecoder.SCHEMA_VERSION);
                    var value = new Credit(decoder.amount(), decoder.memo());
                    return new SbeDecoded<>(value, decoder.encodedLength());
                });
    }

    /**
     * Maps an empty query body without manufacturing business fields.
     */
    public static SbeMessageCodec<Balance> balance() {
        return mapping(Balance.class, type(BalanceEncoder.TEMPLATE_ID, BalanceEncoder.BLOCK_LENGTH),
                value -> BalanceEncoder.BLOCK_LENGTH,
                (value, target) -> new BalanceEncoder().wrap(target, 0),
                source -> {
                    var decoder = new BalanceDecoder().wrap(source, 0,
                            BalanceDecoder.BLOCK_LENGTH, BalanceDecoder.SCHEMA_VERSION);
                    return new SbeDecoded<>(new Balance(), decoder.encodedLength());
                });
    }

    /**
     * Maps a bounded binary query with independent decoded storage.
     */
    public static SbeMessageCodec<Echo> echo() {
        return mapping(Echo.class, type(EchoEncoder.TEMPLATE_ID, EchoEncoder.BLOCK_LENGTH),
                value -> Math.addExact(4, value.body().length),
                (value, target) -> new EchoEncoder().wrap(target, 0)
                        .putBody(value.body(), 0, value.body().length),
                source -> {
                    int length = variableLength(source, EchoDecoder.BLOCK_LENGTH);
                    var decoder = new EchoDecoder().wrap(source, 0,
                            EchoDecoder.BLOCK_LENGTH, EchoDecoder.SCHEMA_VERSION);
                    byte[] bytes = new byte[length];
                    decoder.getBody(bytes, 0, length);
                    return new SbeDecoded<>(new Echo(bytes), decoder.encodedLength());
                });
    }

    /**
     * Encodes nullable business receipts for both write and query results.
     */
    public static SbeMessageCodec<Receipt> receipt() {
        return mapping(Receipt.class, type(ReceiptEncoder.TEMPLATE_ID, ReceiptEncoder.BLOCK_LENGTH),
                value -> ReceiptEncoder.BLOCK_LENGTH + 4 + (value == null ? 0 : utf8Length(value.memo())),
                (value, target) -> new ReceiptEncoder().wrap(target, 0)
                        .present((short) (value == null ? 0 : 1))
                        .balance(value == null ? 0 : value.balance())
                        .memo(value == null ? "" : value.memo()),
                AccountSbeCodecs::decodeReceipt);
    }

    /**
     * Encodes nullable byte-array results with a schema-owned presence flag.
     */
    public static SbeMessageCodec<byte[]> bytes() {
        return mapping(byte[].class, type(BytesEncoder.TEMPLATE_ID, BytesEncoder.BLOCK_LENGTH),
                value -> Math.addExact(BytesEncoder.BLOCK_LENGTH + 4, value == null ? 0 : value.length),
                (value, target) -> {
                    byte[] body = value == null ? new byte[0] : value;
                    new BytesEncoder().wrap(target, 0).present((short) (value == null ? 0 : 1))
                            .putBody(body, 0, body.length);
                },
                AccountSbeCodecs::decodeBytes);
    }

    private static SbeDecoded<Receipt> decodeReceipt(DirectBuffer source) {
        variableLength(source, ReceiptDecoder.BLOCK_LENGTH);
        var decoder = new ReceiptDecoder().wrap(source, 0,
                ReceiptDecoder.BLOCK_LENGTH, ReceiptDecoder.SCHEMA_VERSION);
        short present = decoder.present();
        long balance = decoder.balance();
        String memo = decoder.memo();
        requirePresence(present);
        if (present == 0 && (balance != 0 || !memo.isEmpty())) {
            throw new IllegalArgumentException("noncanonical null receipt");
        }
        return new SbeDecoded<>(present == 0 ? null : new Receipt(balance, memo), decoder.encodedLength());
    }

    private static SbeDecoded<byte[]> decodeBytes(DirectBuffer source) {
        int length = variableLength(source, BytesDecoder.BLOCK_LENGTH);
        var decoder = new BytesDecoder().wrap(source, 0,
                BytesDecoder.BLOCK_LENGTH, BytesDecoder.SCHEMA_VERSION);
        short present = decoder.present();
        requirePresence(present);
        if (present == 0 && length != 0) {
            throw new IllegalArgumentException("noncanonical null bytes");
        }
        byte[] value = new byte[length];
        decoder.getBody(value, 0, length);
        return new SbeDecoded<>(present == 0 ? null : value, decoder.encodedLength());
    }

    private static int variableLength(DirectBuffer source, int fixedLength) {
        int length = source.getInt(fixedLength, ByteOrder.LITTLE_ENDIAN);
        if (length < 0 || length > source.capacity() - fixedLength - 4) {
            throw new IllegalArgumentException("invalid variable field length");
        }
        return length;
    }

    private static int utf8Length(String value) {
        if (value.length() > 32768) {
            throw new IllegalArgumentException("memo too large");
        }
        return value.getBytes(StandardCharsets.UTF_8).length;
    }

    private static void requirePresence(short present) {
        if (present != 0 && present != 1) {
            throw new IllegalArgumentException("invalid presence flag");
        }
    }

    private static SbeMessageType type(int template, int blockLength) {
        return new SbeMessageType(CreditEncoder.SCHEMA_ID, template, CreditEncoder.SCHEMA_VERSION, blockLength);
    }

    private static <T> SbeMessageCodec<T> mapping(
            Class<T> javaType, SbeMessageType messageType, ToIntFunction<T> length,
            BiConsumer<T, MutableDirectBuffer> encoder, Function<DirectBuffer, SbeDecoded<T>> decoder) {
        return new SbeMessageCodec<>() {
            @Override
            public Class<T> javaType() {
                return javaType;
            }

            @Override
            public SbeMessageType messageType() {
                return messageType;
            }

            @Override
            public int encodedLength(T value) {
                return length.applyAsInt(value);
            }

            @Override
            public void encode(T value, MutableDirectBuffer target) {
                encoder.accept(value, target);
            }

            @Override
            public SbeDecoded<T> decode(DirectBuffer source) {
                return decoder.apply(source);
            }
        };
    }
}
