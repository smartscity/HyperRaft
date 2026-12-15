import com.sun.management.ThreadMXBean;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.runtime.peer.RaftPeerCodec;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.function.Function;

/**
 * Counts Java heap bytes allocated by a fixed number of synchronous body
 * encodings. No clocks, networks, transport frames or peer reuse are involved.
 */
final class EncodingAllocation {
    private static final int WARMUP = 32;
    private static final int COUNT = 128;
    private static final String OPTION = "hyperraft.experimental.compactEncoding";

    public static void main(String[] args) {
        ThreadMXBean bean = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
        if (bean == null || !bean.isThreadAllocatedMemorySupported() || !bean.isThreadAllocatedMemoryEnabled()) {
            throw new IllegalStateException("enabled per-thread allocation counters required");
        }
        System.clearProperty(OPTION);
        var reference = RaftPeerCodec.replicationEncoder();
        System.setProperty(OPTION, "true");
        var compact = RaftPeerCodec.replicationEncoder();
        System.clearProperty(OPTION);
        System.out.println("entries payloadBytes bodyBytes calls referenceBytes compactBytes");
        for (int length : new int[] {29, 1024}) {
            var message = request(length);
            var expected = RaftPeerCodec.encode(message);
            if (!RaftPeerCodec.replication(expected).equals(message)) {
                throw new AssertionError("reference round trip");
            }
            count(bean, message, expected, reference, WARMUP);
            count(bean, message, expected, compact, WARMUP);
            long before = count(bean, message, expected, reference, COUNT);
            long after = count(bean, message, expected, compact, COUNT);
            System.out.printf("%d %d %d %d %d %d%n",
                    message.entries().size(), length, expected.length, COUNT, before, after);
        }
    }

    private static Replication request(int length) {
        var entries = new ArrayList<LogEntry>();
        for (int index = 1; index <= 32; index++) {
            var payload = new byte[length];
            Arrays.fill(payload, (byte) index);
            entries.add(new LogEntry(index, 1, payload));
        }
        return new Replication(1, new NodeId("node-1"), 0, 0, 0, entries);
    }

    private static long count(ThreadMXBean bean, Replication message, byte[] expected,
                              Function<Replication, byte[]> encoder, int repetitions) {
        long id = Thread.currentThread().threadId();
        long start = bean.getThreadAllocatedBytes(id);
        for (int i = 0; i < repetitions; i++) {
            if (!Arrays.equals(expected, encoder.apply(message))) {
                throw new AssertionError("body mismatch");
            }
        }
        long end = bean.getThreadAllocatedBytes(id);
        if (start < 0 || end <= start) {
            throw new IllegalStateException("allocation counter unavailable");
        }
        return end - start;
    }
}
