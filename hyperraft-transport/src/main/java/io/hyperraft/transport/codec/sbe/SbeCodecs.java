package io.hyperraft.transport.codec.sbe;

import io.hyperraft.core.command.Command;
import io.hyperraft.core.query.Query;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.QueryCodec;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Assembles application-owned SBE mappings into the existing business codec APIs.
 *
 * <p>The result is immutable and shareable. Adapters must honor their concurrent
 * invocation contract. Selection is explicit at startup and adds no transport,
 * worker or shutdown lifecycle. Default codecs remain independently available.
 */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class SbeCodecs {
    public static final int MAX_REQUEST_BINDINGS = 1024;
    public static final int MAX_SCHEMA_PROVIDERS = 1024;

    private final CommandCodec commands;
    private final QueryCodec queries;

    /**
     * Starts a caller-confined, bounded application schema assembly.
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Discovers application mappings once using the startup thread context class loader.
     *
     * <p>No loader or provider is retained. Missing, empty, conflicting or broken
     * providers fail assembly; discovery never falls back to record encoding.
     */
    public static SbeCodecs load() {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            loader = SbeSchemaProvider.class.getClassLoader();
        }
        Builder builder = builder();
        int count = 0;
        try {
            var providers = ServiceLoader.load(SbeSchemaProvider.class, loader).iterator();
            while (providers.hasNext()) {
                if (count++ >= MAX_SCHEMA_PROVIDERS) {
                    throw new IllegalArgumentException("SBE schema provider capacity exceeded");
                }
                providers.next().register(builder);
            }
        } catch (ServiceConfigurationError failure) {
            throw new IllegalArgumentException("Cannot load SBE schema providers", failure);
        }
        if (count == 0 || builder.registrations.isEmpty()) {
            throw new IllegalArgumentException(
                    "codec=SBE requires SbeSchemaProvider registrations in META-INF/services");
        }
        return builder.build();
    }

    /**
     * Returns the command and write-result strategy for Client and Server injection.
     */
    public CommandCodec commands() {
        return commands;
    }

    /**
     * Returns the query and query-result strategy for Client and Server injection.
     */
    public QueryCodec queries() {
        return queries;
    }

    /**
     * Collects finite request/result mappings and validates identity uniqueness.
     *
     * <p>A built instance is independent of later builder changes. Reuse the same
     * result adapter instance when several requests share one SBE result message.
     */
    public static final class Builder {
        private final List<SbeBindings.Registration> registrations = new ArrayList<>();

        private Builder() {}

        /**
         * Binds a command to its typed result, including an explicit null encoding if needed.
         */
        public <R, C extends Command<R>> Builder command(
                SbeMessageCodec<C> request, SbeMessageCodec<R> result) {
            return add(request, result, Command.class);
        }

        /**
         * Binds a query to its typed result without changing read consistency semantics.
         */
        public <R, Q extends Query<R>> Builder query(
                SbeMessageCodec<Q> request, SbeMessageCodec<R> result) {
            return add(request, result, Query.class);
        }

        /**
         * Rejects ambiguous registrations and publishes immutable codec strategies.
         */
        public SbeCodecs build() {
            var bindings = new SbeBindings(List.copyOf(registrations));
            return new SbeCodecs(new SbeCommandCodec(bindings), new SbeQueryCodec(bindings));
        }

        private Builder add(SbeMessageCodec<?> request, SbeMessageCodec<?> result, Class<?> contract) {
            if (registrations.size() >= MAX_REQUEST_BINDINGS) {
                throw new IllegalArgumentException("SBE request binding capacity exceeded");
            }
            registrations.add(new SbeBindings.Registration(request, result, contract));
            return this;
        }
    }
}
