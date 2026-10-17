package io.hyperraft.transport.codec;

/**
 * Selects the paired business request/result encoding once at application startup.
 *
 * <p>This setting does not select a transport or migrate persisted payloads.
 */
public enum CodecFormat {
    RECORD,
    SBE
}
