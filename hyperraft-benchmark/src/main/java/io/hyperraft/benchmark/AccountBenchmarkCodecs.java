package io.hyperraft.benchmark;

import io.hyperraft.benchmark.account.AccountCodec;
import io.hyperraft.benchmark.account.AccountSbeCodecs;
import io.hyperraft.transport.codec.CommandCodec;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;

/**
 * Selects one explicit business representation for matched normal-account controls.
 *
 * <p>Selection occurs during fleet assembly, never per request. LEGACY remains the
 * default. SBE uses fresh isolated data and rejects precomputed or differently
 * padded cases; it never guesses a codec from persisted bytes. Both engines use
 * this factory and publish its schema identity separately from their Raft settings.
 */
public final class AccountBenchmarkCodecs {
    public static final String PROPERTY = "benchmark.accountCodec";

    private AccountBenchmarkCodecs() {
    }

    /**
     * Builds the explicitly selected normal request/result strategy.
     */
    public static CommandCodec createNormal() {
        return selected() == Format.SBE ? AccountSbeCodecs.create() : new AccountCodec();
    }

    static CommandCodec forMode(AccountComparisonTarget.Mode mode) {
        if (selected() == Format.SBE && mode != AccountComparisonTarget.Mode.NORMAL) {
            throw new IllegalArgumentException("account SBE supports NORMAL only");
        }
        return createNormal();
    }

    static CommandCodec forPayload(int bytes) {
        if (selected() == Format.LEGACY) {
            return new AccountPayloadCodec(bytes);
        }
        if (bytes != 32) {
            throw new IllegalArgumentException("account SBE request is exactly 32 bytes");
        }
        return AccountSbeCodecs.create();
    }

    /**
     * Reports the chosen business format, exact fixed sizes and source schema hash.
     */
    public static Map<String, Object> metadata() {
        boolean sbe = selected() == Format.SBE;
        return metadata(sbe ? 32 : 29);
    }

    /**
     * Reports the actual matrix payload size, including validated legacy padding.
     */
    public static Map<String, Object> metadata(int requestBytes) {
        boolean sbe = selected() == Format.SBE;
        if (requestBytes < 29 || requestBytes > 32768 || (sbe && requestBytes != 32)) {
            throw new IllegalArgumentException("account codec payload size");
        }
        return Map.of("codec", sbe ? "SBE" : "LEGACY", "schemaId", sbe ? 4201 : 0,
                "schemaVersion", 1, "schemaSha256", sbe ? schemaHash() : "N/A",
                "requestBytes", requestBytes, "resultBytes", 41);
    }

    private static Format selected() {
        return Format.valueOf(System.getProperty(PROPERTY, "LEGACY").trim().toUpperCase(Locale.ROOT));
    }

    private static String schemaHash() {
        try (var input = AccountBenchmarkCodecs.class.getResourceAsStream("/account-normal.xml")) {
            if (input == null) {
                throw new IllegalStateException("account SBE schema resource missing");
            }
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.readAllBytes()));
        } catch (IOException | NoSuchAlgorithmException failure) {
            throw new IllegalStateException("cannot identify account SBE schema", failure);
        }
    }

    private enum Format {
        LEGACY,
        SBE
    }
}
