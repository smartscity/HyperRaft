package io.hyperraft.benchmark.diagnostics;

import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;
import com.alipay.sofa.jraft.core.NodeImpl;
import com.alipay.sofa.jraft.entity.LogEntry;
import com.alipay.sofa.jraft.rpc.RpcRequests.AppendEntriesRequest;
import com.alipay.sofa.jraft.rpc.RpcRequests.AppendEntriesResponse;
import java.lang.instrument.Instrumentation;
import java.util.List;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;

/**
 * JVM-start diagnostic interceptors for the pinned native JRaft binary.
 *
 * <p>Advice only observes arguments and timestamps. It does not replace methods,
 * mutate protocol state or alter return values. Missing events fail offline gates.
 */
public final class JraftStageAgent {
    private JraftStageAgent() {}

    public static void premain(String arguments, Instrumentation instrumentation) {
        if (Boolean.getBoolean("benchmark.atomicWriteProbes")) {
            AtomicWriteStageAgent.install(instrumentation);
        }
        if (Boolean.getBoolean("benchmark.admissionProbes")) {
            AdmissionStageAgent.install(instrumentation);
        }
        if (Boolean.getBoolean("benchmark.normalWriteProbes")) {
            NormalWriteStageAgent.install(instrumentation);
        }
        if (Boolean.getBoolean("benchmark.replicationProbes")) {
            NormalReplicationStageAgent.install(instrumentation);
        }
        if (Boolean.getBoolean("benchmark.sendPathProbes")) {
            SendPathStageAgent.install(instrumentation);
            OutboundPublicationStageAgent.install(instrumentation);
        }
        new AgentBuilder.Default()
                .disableClassFormatChanges()
                .with(AgentBuilder.Listener.StreamWriting.toSystemError().withErrorsOnly())
                .type(named("com.alipay.sofa.jraft.storage.impl.LogManagerImpl"))
                .transform((builder, type, loader, module, domain) -> builder.visit(
                        Advice.to(Accept.class).on(named("appendEntries").and(takesArguments(2)))))
                .type(named("com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage"))
                .transform((builder, type, loader, module, domain) -> builder.visit(
                        Advice.to(Io.class).on(named("appendEntries").and(takesArguments(1)))))
                .type(named("com.alipay.sofa.jraft.rpc.impl.core.DefaultRaftClientService"))
                .transform((builder, type, loader, module, domain) -> builder.visit(
                        Advice.to(Send.class).on(named("appendEntries").and(takesArguments(4)))))
                .type(named("com.alipay.sofa.jraft.core.Replicator"))
                .transform((builder, type, loader, module, domain) -> builder.visit(
                        Advice.to(Ack.class).on(named("onAppendEntriesReturned").and(takesArguments(8)))))
                .type(named("com.alipay.sofa.jraft.core.FSMCallerImpl"))
                .transform((builder, type, loader, module, domain) -> builder.visit(
                        Advice.to(Commit.class).on(named("onCommitted").and(takesArguments(1)))))
                .installOn(instrumentation);
    }

    public static class Accept {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static void enter(@Advice.FieldValue("logStorage") Object storage,
                                 @Advice.Argument(0) List<LogEntry> entries) throws Exception {
            AccountStageTrace.accept(storage, entries);
        }
    }

    public static class Io {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static AccountStageTrace.IoSpan enter(@Advice.FieldValue("path") String path,
                                                     @Advice.Argument(0) List<LogEntry> entries) {
            return AccountStageTrace.io(path, entries);
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter AccountStageTrace.IoSpan span,
                                @Advice.Return int result, @Advice.Thrown Throwable failure) {
            if (span != null) {
                span.finish(result, failure);
            }
        }
    }

    public static class Send {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static void enter(@Advice.Argument(1) AppendEntriesRequest request) {
            if (AccountStageTrace.enabled() && request.getEntriesCount() > 0) {
                AccountStageTrace.point("SEND", request.getServerId(), request.getPrevLogIndex() + 1,
                        request.getPrevLogIndex() + request.getEntriesCount());
            }
        }
    }

    public static class Ack {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static void enter(@Advice.Argument(3) Object header,
                                 @Advice.Argument(4) AppendEntriesResponse response,
                                 @Advice.Argument(7) Object replicator) throws Exception {
            AccountStageTrace.ack(header, response, replicator);
        }
    }

    public static class Commit {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static void enter(@Advice.FieldValue("node") NodeImpl node, @Advice.Argument(0) long index) {
            if (AccountStageTrace.enabled()) {
                AccountStageTrace.point("COMMIT_READY", node.getNodeId().getPeerId().toString(), index, index);
            }
        }
    }
}
