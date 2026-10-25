package diagnostic;

import java.lang.instrument.Instrumentation;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.jar.JarFile;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.implementation.bytecode.assign.Assigner;
import static net.bytebuddy.matcher.ElementMatchers.*;

/** Whitelisted method spans; changes no queue, force, ACK, or completion boundary. */
public final class Agent {
    public static void premain(String arguments, Instrumentation instrumentation) throws Exception {
        Path directory = Path.of(Agent.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParent();
        instrumentation.appendToBootstrapClassLoaderSearch(new JarFile(directory.resolve("trace-helper.jar").toFile()));
        Trace.start(arguments);
        Map<String, String[]> targets = new LinkedHashMap<>();
        targets.put("io.hyperraft.benchmark.BenchmarkRunner", new String[] {"drive", "send"});
        targets.put("io.hyperraft.benchmark.CounterCodec", new String[] {"encode", "decode"});
        targets.put("io.hyperraft.client.request.ClientWrites", new String[] {"execute", "response"});
        targets.put("io.hyperraft.client.request.WriteExchange", new String[] {"start", "offered", "response"});
        targets.put("io.hyperraft.transport.rpc.WriteRpcCodec", new String[] {"encodeRequest", "decodeRequest", "encodeResponse", "decodeResponse"});
        targets.put("io.hyperraft.transport.aeron.rpc.AeronWriteClient", new String[] {"send"});
        targets.put("io.hyperraft.transport.aeron.rpc.AeronWriteServer", new String[] {"send"});
        targets.put("io.hyperraft.server.write.GroupWrites", new String[] {"accept", "receipt"});
        targets.put("io.hyperraft.runtime.replica.ReplicaInbox", new String[] {"append", "receive"});
        targets.put("io.hyperraft.runtime.replica.LeaderAppendFlow", new String[] {"append"});
        targets.put("io.hyperraft.runtime.replica.ReplicaStorage", new String[] {"submit"});
        targets.put("io.hyperraft.runtime.replica.LeaderReplicationFlow", new String[] {"replicate", "onResult"});
        targets.put("io.hyperraft.runtime.replica.LeaderReplicationSession", new String[] {"track", "acknowledge"});
        targets.put("io.hyperraft.runtime.replica.FollowerAppendFlow", new String[] {"onReplication"});
        targets.put("io.hyperraft.runtime.replica.ReplicaPeerChannel", new String[] {"replicate", "replicationResult"});
        targets.put("io.hyperraft.runtime.state.WriteApplication", new String[] {"bind", "applied"});
        targets.put("io.hyperraft.runtime.state.ApplyCoordinator", new String[] {"request"});
        targets.put("io.hyperraft.runtime.state.StateStripe", new String[] {"offerApply", "execute"});
        targets.put("io.hyperraft.runtime.state.ApplyGroup", new String[] {"apply"});
        targets.put("io.hyperraft.storage.log.FileLogStorage", new String[] {"append", "replaceSuffix", "commit", "read"});
        targets.put("io.hyperraft.storage.log.LogSegment", new String[] {"append", "read", "create"});
        targets.put("io.hyperraft.storage.log.LogRecordCodec", new String[] {"encode"});
        targets.put("io.hyperraft.storage.log.DurableLogMetadata", new String[] {"save"});
        targets.put("io.hyperraft.storage.file.AtomicStorageFile", new String[] {"replace"});
        targets.put("sun.nio.ch.FileChannelImpl", new String[] {"force", "write", "read", "open", "implCloseChannel"});
        targets.put("java.nio.file.Files", new String[] {"move"});
        targets.put("io.hyperraft.benchmark.JraftBenchmarkClient", new String[] {"execute", "finish"});
        targets.put("io.hyperraft.benchmark.JraftCounterRpc", new String[] {"handleRequest"});
        targets.put("io.hyperraft.benchmark.JraftCounterStateMachine", new String[] {"onApply"});
        targets.put("io.hyperraft.benchmark.JraftCounterStateMachine$Completion", new String[] {"applied"});
        targets.put("com.alipay.sofa.jraft.core.NodeImpl", new String[] {"apply", "executeApplyingTasks", "handleAppendEntriesRequest"});
        targets.put("com.alipay.sofa.jraft.storage.impl.LogManagerImpl", new String[] {"appendEntries", "appendToStorage"});
        targets.put("com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage", new String[] {"appendEntries", "appendEntry", "executeBatch"});
        targets.put("org.rocksdb.RocksDB", new String[] {"write"});
        targets.put("com.alipay.sofa.jraft.rpc.impl.AbstractClientService", new String[] {"invokeWithDone"});
        targets.put("com.alipay.sofa.jraft.rpc.impl.core.DefaultRaftClientService", new String[] {"appendEntries"});
        targets.put("com.alipay.sofa.jraft.core.Replicator", new String[] {"onAppendEntriesReturned"});
        targets.put("com.alipay.sofa.jraft.core.BallotBox", new String[] {"commitAt"});
        targets.put("com.alipay.sofa.jraft.core.FSMCallerImpl", new String[] {"onCommitted", "doCommitted"});
        AgentBuilder builder = new AgentBuilder.Default(new net.bytebuddy.ByteBuddy().ignore(none())).disableClassFormatChanges()
                .with(AgentBuilder.RedefinitionStrategy.RETRANSFORMATION)
                .ignore(nameStartsWith("net.bytebuddy.").or(nameStartsWith("diagnostic.")))
                .assureReadEdgeFromAndTo(instrumentation, Trace.class)
                .with(AgentBuilder.Listener.StreamWriting.toSystemError().withErrorsOnly());
        for (var entry : targets.entrySet()) {
            String[] methods = entry.getValue();
            var selected = namedOneOf(methods);
            if (entry.getKey().matches(".*(LeaderAppendFlow|LeaderReplicationFlow|FollowerAppendFlow)")) {
                selected = selected.or(nameStartsWith("lambda$"));
            }
            var selection = selected;
            builder = builder.type(named(entry.getKey())).transform((target, type, loader, module, domain) ->
                    target.visit(Advice.to(SpanAdvice.class).on(isMethod().and(not(isNative()))
                            .and(selection).and(not(returns(void.class)))))
                            .visit(Advice.to(VoidAdvice.class).on(isMethod().and(not(isNative()))
                                    .and(selection).and(returns(void.class)))));
        }
        builder.installOn(instrumentation);
    }

    public static class SpanAdvice {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static Object enter(@Advice.Origin("#t.#m") String method,
                                   @Advice.This(optional = true) Object self,
                                   @Advice.AllArguments Object[] arguments) {
            return Trace.enter(method, self, arguments);
        }
        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter Object token,
                                @Advice.Return(typing = Assigner.Typing.DYNAMIC) Object returned,
                                @Advice.Thrown Throwable error) {
            Trace.exit(token, returned, error);
        }
    }

    public static class VoidAdvice {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static Object enter(@Advice.Origin("#t.#m") String method,
                                   @Advice.This(optional = true) Object self,
                                   @Advice.AllArguments Object[] arguments) {
            return Trace.enter(method, self, arguments);
        }
        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter Object token, @Advice.Thrown Throwable error) {
            Trace.exit(token, null, error);
        }
    }
}
