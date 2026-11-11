package io.hyperraft.benchmark.diagnostics;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.protocol.Replication;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;

import java.lang.instrument.Instrumentation;
import java.util.List;

import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

/**
 * Adds opt-in observations of peer opportunities and storage-slot ownership.
 *
 * <p>Advice changes no arguments, returns, state or completion semantics. Slot
 * completion uses method-entry time because its callback can submit new work.
 */
public final class NormalReplicationStageAgent {
    private NormalReplicationStageAgent() {}

    /**
     * Installs the same observer on original and candidate runtime classes.
     */
    public static void install(Instrumentation instrumentation) {
        new AgentBuilder.Default()
                .disableClassFormatChanges()
                .with(AgentBuilder.Listener.StreamWriting.toSystemError().withErrorsOnly())
                .type(named("io.hyperraft.runtime.replica.LeaderReplicationFlow"))
                .transform((builder, type, loader, module, domain) -> builder.visit(
                        Advice.to(Prepare.class).on(named("prepareAppend").and(takesArguments(1)))))
                .type(named("io.hyperraft.runtime.replica.LeaderReplicationSession"))
                .transform((builder, type, loader, module, domain) -> builder
                        .visit(Advice.to(Track.class).on(named("track").and(takesArguments(4))))
                        .visit(Advice.to(Ack.class).on(named("acknowledge").and(takesArguments(2))))
                        .visit(Advice.to(Retry.class).on(named("retry").and(takesArguments(2))))
                        .visit(Advice.to(Read.class).on(named("readBatch").and(takesArguments(1))))
                        .visit(Advice.to(Memory.class).on(named("tryNextInMemory").and(takesArguments(3)))))
                .type(named("io.hyperraft.runtime.replica.AcceptedLeaderLog"))
                .transform((builder, type, loader, module, domain) -> builder.visit(
                        Advice.to(AcceptedMemory.class).on(named("next").and(takesArguments(5)))))
                .type(named("io.hyperraft.runtime.replica.ReplicaStorage"))
                .transform((builder, type, loader, module, domain) -> builder
                        .visit(Advice.to(Submit.class).on(named("submit").and(takesArguments(4).or(takesArguments(5)))))
                        .visit(Advice.to(QueuedSubmit.class).on(named("submit").and(takesArguments(6))))
                        .visit(Advice.to(Complete.class).on(named("complete").and(
                                type.getDeclaredMethods().filter(named("complete")
                                        .and(takesArguments(boolean.class))).isEmpty()
                                        ? takesArguments(0) : takesArguments(boolean.class)))))
                .installOn(instrumentation);
    }

    public static class Prepare {
        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.FieldValue("session") Object session,
                                @Advice.Return Object plan,
                                @Advice.Argument(0) List<LogEntry> entries) {
            PeerReplicationProbe.prepared(session, plan, entries);
        }
    }

    public static class Track {
        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.Argument(0) NodeId peer, @Advice.Argument(1) long id,
                                @Advice.Argument(2) Replication request) {
            PeerReplicationProbe.tracked(peer, id, request);
        }
    }

    public static class Ack {
        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.Argument(0) Object reply, @Advice.Argument(1) long term,
                                @Advice.Return Object decision) {
            PeerReplicationProbe.acknowledged(reply, term, decision);
        }
    }

    public static class Retry {
        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.Argument(0) NodeId peer, @Advice.Return Object request) {
            PeerReplicationProbe.retried(peer, request);
        }
    }

    public static class Read {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static NormalWriteProbe.Sample enter(@Advice.Argument(0) long next) {
            return NormalWriteProbe.begin("REPLICATION_READ", next, next - 1, "", "");
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter NormalWriteProbe.Sample sample,
                                @Advice.Return List<LogEntry> entries,
                                @Advice.Thrown Throwable failure) {
            if (sample != null) {
                long bytes = 0;
                if (entries != null && !entries.isEmpty()) {
                    sample.lastIndex = entries.getLast().index();
                    for (LogEntry entry : entries) {
                        bytes += entry.payloadLength();
                    }
                }
                NormalWriteProbe.finish(sample, entries == null ? 0 : entries.size(), bytes, failure);
            }
        }
    }

    public static class Memory {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static NormalWriteProbe.Sample enter() {
            return NormalWriteProbe.begin("REPLICATION_MEMORY", 0, 0, "", "");
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter NormalWriteProbe.Sample sample,
                                @Advice.Return Replication request,
                                @Advice.Thrown Throwable failure) {
            if (sample != null && request != null) {
                sample.firstIndex = request.prevLogIndex() + 1;
                sample.lastIndex = request.prevLogIndex() + request.entries().size();
            }
            NormalWriteProbe.finish(sample, request == null ? 0 : request.entries().size(),
                    request == null ? 0 : request.entries().stream().mapToLong(LogEntry::payloadLength).sum(), failure);
        }
    }

    /**
     * Retains the accepted-prefix source separately from durable cache reads.
     */
    public static class AcceptedMemory {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static NormalWriteProbe.Sample enter() {
            return NormalWriteProbe.begin("REPLICATION_ACCEPTED_MEMORY", 0, 0, "", "");
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter NormalWriteProbe.Sample sample,
                                @Advice.Return Replication request,
                                @Advice.Thrown Throwable failure) {
            if (sample != null && request != null) {
                sample.firstIndex = request.prevLogIndex() + 1;
                sample.lastIndex = request.prevLogIndex() + request.entries().size();
            }
            NormalWriteProbe.finish(sample, request == null ? 0 : request.entries().size(),
                    request == null ? 0 : request.entries().stream().mapToLong(LogEntry::payloadLength).sum(), failure);
        }
    }

    public static class Submit {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static NormalWriteProbe.Sample enter() {
            return NormalWriteProbe.begin("STORAGE_SUBMIT", 0, 0, "", "");
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter NormalWriteProbe.Sample sample,
                                @Advice.FieldValue("pending") Object pending,
                                @Advice.Thrown Throwable failure) {
            if (sample != null && pending == null) {
                sample.stage = "STORAGE_REJECTED";
            }
            NormalWriteProbe.finish(sample, pending == null ? 0 : 1, 0, failure);
        }
    }

    public static class Complete {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static long enter() {
            return System.nanoTime();
        }

        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.Enter long started, @Advice.Return boolean completed) {
            if (completed) {
                NormalWriteProbe.Sample sample = NormalWriteProbe.begin("STORAGE_COMPLETE", 0, 0, "", "");
                if (sample != null) {
                    sample.startNanos = started;
                    NormalWriteProbe.finish(sample, 1, 0, null);
                }
            }
        }
    }

    /**
     * Marks retained queue commands separately from historical single storage slots.
     * Scalar index bounds correlate admission receipts with coalesced physical I/O.
     */
    public static class QueuedSubmit {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static NormalWriteProbe.Sample enter(@Advice.Argument(0) Object write,
                                                   @Advice.Argument(1) Object kind) {
            return queued(write, kind.toString());
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter NormalWriteProbe.Sample sample,
                                @Advice.Thrown Throwable failure) {
            NormalWriteProbe.finish(sample, sample == null ? 0
                    : Math.max(0, sample.lastIndex - sample.firstIndex + 1), 0, failure);
        }
    }

    /**
     * Reads immutable command shape only; never invokes protocol or I/O behavior.
     */
    public static NormalWriteProbe.Sample queued(Object write, String kind) {
        long first = 0;
        long last = -1;
        try {
            if (kind.equals("APPEND")) {
                var accessor = write.getClass().getDeclaredMethod("batch");
                accessor.setAccessible(true);
                var entries = (List<?>) accessor.invoke(write);
                first = ((LogEntry) entries.getFirst()).index();
                last = ((LogEntry) entries.getLast()).index();
            }
            return NormalWriteProbe.begin("STORAGE_ENQUEUE_" + kind, first, last, "", "");
        } catch (ReflectiveOperationException | RuntimeException failure) {
            var sample = NormalWriteProbe.begin("STORAGE_PROBE_FAILED", first, last, "", "");
            NormalWriteProbe.finish(sample, 0, 0, failure);
            return null;
        }
    }
}
