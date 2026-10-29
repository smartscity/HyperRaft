package io.hyperraft.benchmark;

import com.alipay.sofa.jraft.Node;
import com.alipay.sofa.jraft.entity.Task;
import com.alipay.sofa.jraft.rpc.RpcContext;
import com.alipay.sofa.jraft.rpc.RpcProcessor;
import java.nio.ByteBuffer;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import io.hyperraft.core.identity.GroupId;
import lombok.RequiredArgsConstructor;

/**
 * Benchmark-only native Bolt write endpoint routing to an exact Counter Group.
 *
 * <p>The shared bounded RPC worker submits once and releases its thread. The
 * apply result schedules response delivery on that same owned worker pool;
 * neither the native RPC poller nor the FSM thread waits or sends a response.
 * Timeout is an unknown outcome and never cancels or retries an accepted task.
 */
@RequiredArgsConstructor
final class JraftCounterRpc implements RpcProcessor<byte[]> {
    private final Function<GroupId, Node> nodes;
    private final Executor worker;

    @Override
    public String interest() {
        return byte[].class.getName();
    }

    @Override
    public Executor executor() {
        return worker;
    }

    @Override
    public void handleRequest(RpcContext context, byte[] request) {
        try {
            var decoded = JraftCounterRequest.decode(request);
            Node node = nodes.apply(decoded.group());
            if (node == null || !node.isLeader()) {
                throw new IllegalArgumentException("invalid Counter request or non-leader");
            }
            byte[] payload = decoded.payload();
            new CounterCodec().decode(payload);
            var completion = new JraftCounterStateMachine.Completion();
            node.apply(new Task(ByteBuffer.wrap(payload), completion));
            completion.result().orTimeout(30, TimeUnit.SECONDS)
                    .whenCompleteAsync((value, failure) -> context.sendResponse(
                            failure == null ? new long[] {0, value} : new long[] {1, 0}), worker);
        } catch (Exception failure) {
            context.sendResponse(new long[] {1, 0});
        }
    }
}
