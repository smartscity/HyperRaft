package io.hyperraft.transport.codec.sbe.example;

import io.hyperraft.transport.codec.sbe.SbeCodecs;
import io.hyperraft.transport.codec.sbe.SbeSchemaProvider;

/**
 * Packages the account application's generated mappings for startup SPI discovery.
 */
public final class AccountSbeSchemaProvider implements SbeSchemaProvider {
    @Override
    public void register(SbeCodecs.Builder builder) {
        var receipt = AccountSbeCodecs.receipt();
        builder.command(AccountSbeCodecs.credit(), receipt)
                .query(AccountSbeCodecs.balance(), receipt)
                .query(AccountSbeCodecs.echo(), AccountSbeCodecs.bytes());
    }
}
