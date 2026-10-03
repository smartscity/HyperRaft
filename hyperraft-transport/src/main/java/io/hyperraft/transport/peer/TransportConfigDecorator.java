package io.hyperraft.transport.peer;

/**
 * A transport wrapper that retains its underlying configuration for other
 * channels sharing the same physical transport, such as client RPC.
 */
public interface TransportConfigDecorator extends TransportConfig {
    TransportConfig delegate();
}
