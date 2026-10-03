package io.hyperraft.client.request;

import io.hyperraft.client.channel.ClientChannel;
import io.hyperraft.client.routing.ClientRouter;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.command.WriteResult;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteRpcCodec;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ClientWrites {
    private final ClusterId cluster;
    private final CommandCodec codec;
    private final ClientRouter router;
    private final ClientChannel channel;
    private final ClientRequests<WriteExchange> requests;
    private final AtomicBoolean dropNextResponse = new AtomicBoolean();

    CompletableFuture<WriteResult> execute(GroupId group, Command command, Duration timeout) {
        Objects.requireNonNull(group, "groupId");
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(timeout, "timeout");
        long deadline;
        try {
            deadline = RequestDeadline.after(timeout);
        } catch (IllegalArgumentException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        return requests.submit(
                (id, release) -> {
                    byte[] payload = codec.encode(command);
                    if (payload == null || payload.length > WriteRpcCodec.MAX_COMMAND_BYTES) {
                        throw new IllegalArgumentException("Command payload exceeds 32 KiB");
                    }
                    var request =
                            new WriteRequest(id, cluster, group, channel.replyEndpoint(), payload);
                    return new WriteExchange(request, deadline, router, channel, release);
                },
                exchange -> exchange);
    }

    void response(WriteResponse response) {
        if (dropNextResponse.compareAndSet(true, false)) {
            return;
        }
        WriteExchange exchange = requests.find(response.requestId());
        if (exchange != null) {
            exchange.response(response);
        }
    }

    void dropNextResponse() {
        dropNextResponse.set(true);
    }
}
