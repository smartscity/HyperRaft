package io.hyperraft.core.endpoint;

import java.util.Objects;

public record Endpoint(String host, int port) {
    public Endpoint {
        Objects.requireNonNull(host, "host");
        if (host.isBlank() || port < 1 || port > 65535) {
            throw new IllegalArgumentException("endpoint");
        }
    }

    public static Endpoint parse(String address) {
        Objects.requireNonNull(address, "address");
        int separator = address.lastIndexOf(':');
        if (separator < 1 || separator == address.length() - 1) {
            throw new IllegalArgumentException("endpoint: " + address);
        }
        try {
            return new Endpoint(address.substring(0, separator),
                    Integer.parseInt(address.substring(separator + 1)));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("endpoint: " + address, exception);
        }
    }
}
