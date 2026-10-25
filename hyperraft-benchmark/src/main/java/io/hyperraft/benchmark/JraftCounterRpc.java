package io.hyperraft.benchmark;

import com.alipay.sofa.jraft.Node;
import com.alipay.sofa.jraft.entity.Task;
import com.alipay.sofa.jraft.rpc.RpcContext;
import com.alipay.sofa.jraft.rpc.RpcProcessor;
import java.nio.ByteBuffer;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;

/**
 * Benchmark-only native Bolt write endpoint for a single Counter Group.
 *
 * <p>The shared bounded RPC worker waits for application and sends the response.
 * Timeout is an unknown outcome and never cancels or retries an accepted task.
 */
@RequiredArgsConstructor
final class JraftCounterRpc implements RpcProcessor<byte[]> {
    private final Node node;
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
    public void handleRequest(RpcContext context, byte[] payload) {
        long[] response;
        try {
            if (!node.isLeader() || payload.length < 12 || payload.length > 16384) {
                throw new IllegalArgumentException("invalid Counter request or non-leader");
            }
            new CounterCodec().decode(payload);
            var completion = new JraftCounterStateMachine.Completion();
            node.apply(new Task(ByteBuffer.wrap(payload), completion));
            response = new long[] {0, completion.result().get(30, TimeUnit.SECONDS)};
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            response = new long[] {1, 0};
        } catch (Exception failure) {
            response = new long[] {1, 0};
        }
        context.sendResponse(response);
    }
}
