package io.hyperraft.transport.codec.sbe;

/**
 * Contributes application-owned generated SBE mappings during startup discovery.
 *
 * <p>Register implementations through Java ServiceLoader. Providers run on the
 * assembly caller and must not retain the builder, start workers or open runtime
 * resources. Keep shared result mappings in the same provider so requests can
 * reuse the same adapter instance. All mappings must be deterministic and thread-safe.
 */
public interface SbeSchemaProvider {
    /**
     * Adds a finite set of command/query and result bindings to the shared builder.
     */
    void register(SbeCodecs.Builder builder);
}
