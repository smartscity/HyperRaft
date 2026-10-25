package diagnostic;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.LogIoObserver;
import java.nio.file.Path;
import java.util.ArrayList;

/**
 * Isolates the existing list append's amortization, preserving every force and
 * the accepted-log metadata fence. Reopen checks are not power-loss tests.
 */
public final class StorageProbe {
    public static void main(String[] args) {
        System.out.println("repeat,batch,entries,forces,force_ms,elapsed_ms,reopen");
        for (int repeat = 1; repeat <= 3; repeat++) {
            int[] sizes = repeat % 2 == 0 ? new int[] {32, 8, 1} : new int[] {1, 8, 32};
            for (int batch : sizes) {
                Observation observer = new Observation();
                Path root = Path.of(args[0], "r" + repeat + "-b" + batch);
                FileLogStorage log = new FileLogStorage(root, new NodeId("probe"), new GroupId("probe"),
                        FileLogStorage.DEFAULT_SEGMENT_BYTES, observer);
                log.append(new LogEntry(1, 1, new byte[32]));
                log.commit(1);
                observer.count = 0;
                observer.nanos = 0;
                long started = System.nanoTime();
                for (int first = 2; first < 66; first += batch) {
                    var entries = new ArrayList<LogEntry>();
                    for (int index = first; index < first + batch; index++) {
                        entries.add(new LogEntry(index, 1, new byte[32]));
                    }
                    log.append(entries);
                    log.commit(first + batch - 1);
                }
                long elapsed = System.nanoTime() - started;
                FileLogStorage reopened = new FileLogStorage(root, new NodeId("probe"), new GroupId("probe"));
                if (reopened.commitIndex() != 65 || reopened.entries(1, 65).size() != 65) {
                    throw new AssertionError("recovered committed prefix differs");
                }
                System.out.printf(java.util.Locale.ROOT, "%d,%d,64,%d,%.6f,%.6f,PASS%n", repeat, batch,
                        observer.count, observer.nanos / 1e6, elapsed / 1e6);
            }
        }
    }

    private static final class Observation implements LogIoObserver {
        long count;
        long nanos;

        @Override
        public void forced(long duration) {
            count++;
            nanos += duration;
        }
    }
}
