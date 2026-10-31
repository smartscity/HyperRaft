package io.hyperraft.benchmark.diagnostics;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.log.LogEntry;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;

import java.lang.instrument.Instrumentation;
import java.nio.file.Path;
import java.util.List;

import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

/**
 * Installs opt-in, benchmark-owned probes on unchanged and candidate runtimes.
 *
 * <p>The same agent JAR is used on both sides of an optimization comparison.
 * No method return, argument, field, queue or protocol decision is modified.
 */
public final class NormalWriteStageAgent {
    private NormalWriteStageAgent() {}

    /**
     * Attaches bounded scalar observations at JVM startup, before runtime loading.
     */
    public static void install(Instrumentation instrumentation) {
        new AgentBuilder.Default()
                .disableClassFormatChanges()
                .with(AgentBuilder.Listener.StreamWriting.toSystemError().withErrorsOnly())
                .type(named("io.hyperraft.storage.log.LogSegment"))
                .transform((builder, type, loader, module, domain) -> builder.visit(
                        Advice.to(Read.class).on(named("readRange").and(takesArguments(3)))))
                .type(named("io.hyperraft.runtime.state.ApplyGroup"))
                .transform((builder, type, loader, module, domain) -> builder.visit(
                        Advice.to(Apply.class).on(named("applyCommitted").and(takesArguments(2)))))
                .type(named("io.hyperraft.runtime.state.CommittedApply"))
                .transform((builder, type, loader, module, domain) -> builder.visit(
                        Advice.to(Queue.class).on(named("execute").and(takesArguments(0)))))
                .type(named("io.hyperraft.storage.log.RecentLogEntries"))
                .transform((builder, type, loader, module, domain) -> builder.visit(
                        Advice.to(Eviction.class).on(named("evictOldest").and(takesArguments(0)))))
                .installOn(instrumentation);
    }

    public static class Read {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static NormalWriteProbe.Sample enter(@Advice.Argument(0) long from,
                                                    @Advice.Argument(1) long to,
                                                    @Advice.FieldValue("path") Path path) {
            return NormalWriteProbe.begin("SEGMENT_READ", from, to, "", path.toString());
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter NormalWriteProbe.Sample sample,
                                @Advice.Return List<LogEntry> entries,
                                @Advice.Thrown Throwable failure) {
            if (sample != null) {
                long bytes = 0;
                if (entries != null) {
                    for (LogEntry entry : entries) {
                        bytes += entry.payloadLength() + 33L;
                    }
                }
                NormalWriteProbe.finish(sample, entries == null ? 0 : entries.size(), bytes, failure);
            }
        }
    }

    public static class Apply {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static NormalWriteProbe.Sample enter(@Advice.FieldValue("appliedIndex") long applied,
                                                    @Advice.FieldValue("groupId") GroupId group) {
            return NormalWriteProbe.begin("APPLY_BATCH", applied + 1, applied, group.value(), "");
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter NormalWriteProbe.Sample sample,
                                @Advice.FieldValue("appliedIndex") long applied,
                                @Advice.Thrown Throwable failure) {
            if (sample != null) {
                sample.lastIndex = applied;
                NormalWriteProbe.finish(sample, applied - sample.firstIndex + 1, 0, failure);
            }
        }
    }

    public static class Queue {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static void enter(@Advice.FieldValue("queuedAt") long queuedAt) {
            NormalWriteProbe.Sample sample = NormalWriteProbe.begin("APPLY_QUEUE", 0, 0, "", "");
            if (sample != null) {
                sample.queueWaitNanos = queuedAt == 0 ? -1 : sample.startNanos - queuedAt;
                NormalWriteProbe.finish(sample, 1, 0, null);
            }
        }
    }

    public static class Eviction {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static void enter() {
            NormalWriteProbe.finish(NormalWriteProbe.begin("CACHE_EVICTION", 0, 0, "", ""), 1, 0, null);
        }
    }
}
