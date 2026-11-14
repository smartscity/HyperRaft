package io.hyperraft.benchmark.diagnostics;

import java.lang.instrument.Instrumentation;
import java.util.Map;
import net.bytebuddy.ByteBuddy;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import static net.bytebuddy.matcher.ElementMatchers.isAbstract;
import static net.bytebuddy.matcher.ElementMatchers.isBridge;
import static net.bytebuddy.matcher.ElementMatchers.isMethod;
import static net.bytebuddy.matcher.ElementMatchers.isNative;
import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.namedOneOf;
import static net.bytebuddy.matcher.ElementMatchers.nameStartsWith;
import static net.bytebuddy.matcher.ElementMatchers.not;
import static net.bytebuddy.matcher.ElementMatchers.none;

/**
 * Installs a finite benchmark-only observation plan for expensive write substeps.
 *
 * <p>The adapter observes original calls, including failures, without replacing
 * arguments, results or native behavior. Bootstrap/JDK methods are not rewritten.
 */
public final class AtomicWriteStageAgent {
    private AtomicWriteStageAgent() {
    }

    public static void install(Instrumentation instrumentation) {
        Map<String, String[]> targets = Map.ofEntries(
                Map.entry("io.hyperraft.benchmark.HyperRaftNormalLane", new String[] {"submit"}),
                Map.entry("io.hyperraft.benchmark.FixedAccountDriver", new String[] {}),
                Map.entry("io.hyperraft.runtime.state.ApplyCoordinator", new String[] {"reserveWrite"}),
                Map.entry("io.hyperraft.runtime.state.PendingApplyResults", new String[] {"reserve", "release"}),
                Map.entry("io.hyperraft.runtime.state.WriteApplication", new String[] {"applied", "published", "bytes", "close", "onCompletion"}),
                Map.entry("io.hyperraft.runtime.state.ApplyResultNotification", new String[] {"publish", "subscribe", "close"}),
                Map.entry("io.hyperraft.server.write.WriteNotice", new String[] {"signal", "consumed", "close"}),
                Map.entry("io.hyperraft.server.write.GroupWrites", new String[] {"accept", "receipt"}),
                Map.entry("io.hyperraft.observability.metric.ClientObservation", new String[] {"inflightAccepted", "inflightReleased", "completed"}),
                Map.entry("io.hyperraft.server.write.PendingWrites", new String[] {"admit", "drain", "finish"}),
                Map.entry("io.hyperraft.server.write.WriteReceipt", new String[] {"outcome", "subscribe", "close", "delivery"}),
                Map.entry("io.hyperraft.server.write.WriteCompletionTracker", new String[] {"submit", "result"}),
                Map.entry("io.hyperraft.server.write.WriteResultStripe", new String[] {"accept", "drain", "deliver"}),
                Map.entry("io.hyperraft.server.write.WriteDeadlines", new String[] {"schedule", "remove"}),
                Map.entry("io.hyperraft.benchmark.JraftAccountLane", new String[] {"submit"}),
                Map.entry("io.hyperraft.benchmark.JraftAccountReplica", new String[] {"append"}),
                Map.entry("io.hyperraft.benchmark.account.AccountCodec", new String[] {
                        "encode", "decode", "encodeResult", "decodeResult", "writeRequest", "readRequest", "writeResult", "readResult"}),
                Map.entry("io.hyperraft.benchmark.account.AccountComputation", new String[] {"prepare", "result"}),
                Map.entry("io.hyperraft.benchmark.account.AccountStateMachine", new String[] {"applyRequest", "install"}),
                Map.entry("io.hyperraft.benchmark.account.AccountHistoryPolicy$2", new String[] {"install"}),
                Map.entry("io.hyperraft.benchmark.account.ReceiptHistory", new String[] {"copyOf", "add", "get"}),
                Map.entry("io.hyperraft.benchmark.account.OutboxHistory", new String[] {"copyOf", "addEvent"}),
                Map.entry("io.hyperraft.runtime.replica.ReplicaInbox", new String[] {"appendWork", "enqueueOwnedAppend"}),
                Map.entry("io.hyperraft.runtime.replica.ReplicaInboxWork$Appends", new String[] {"execute"}),
                Map.entry("io.hyperraft.runtime.replica.LeaderAppendFlow", new String[] {"append", "persist"}),
                Map.entry("io.hyperraft.runtime.replica.LeaderLogReservations", new String[] {"reserve"}),
                Map.entry("io.hyperraft.runtime.replica.ReplicaAgent", new String[] {
                        "step", "stepOwner", "progressWhileStoring", "nextDeadlineNanos"}),
                // Optional current-runtime owners: absence is valid on pinned old runtimes.
                Map.entry("io.hyperraft.runtime.replica.ReplicaDispatcher", new String[] {
                        "doWork", "nextDeadlineNanos", "open", "onOwnerThread"}),
                Map.entry("io.hyperraft.runtime.replica.ReplicaDispatchGeneration", new String[] {
                        "doWork", "enterDuty", "completeExit"}),
                Map.entry("io.hyperraft.runtime.replica.ReplicaSchedule", new String[] {
                        "signal", "claim", "finish", "nextDeadlineNanos", "add", "remove"}),
                Map.entry("io.hyperraft.runtime.replica.ReplicaSchedule$Ticket", new String[] {"run"}),
                Map.entry("io.hyperraft.runtime.replica.ReplicaProtocol", new String[] {"nextDeadlineNanos"}),
                Map.entry("io.hyperraft.runtime.replica.ReplicaReadFlow", new String[] {"nextDeadlineNanos"}),
                Map.entry("io.hyperraft.server.ProtocolShard", new String[] {"requestedWaitNanos", "fail"}),
                Map.entry("io.hyperraft.runtime.replica.ReplicaTurnBudget", new String[] {
                        "begin", "deadline", "completionLimit", "acknowledgementLimit", "appendOpportunity", "nextRound"}),
                Map.entry("io.hyperraft.runtime.replica.ReplicaReadySignal", new String[] {
                        "observeOwner", "signal", "clear"}),
                Map.entry("io.hyperraft.transport.peer.PeerProtocolCodec", new String[] {"encode", "prepare"}),
                Map.entry("io.hyperraft.transport.peer.PeerProtocolCodec$Encoding", new String[] {"writeTo"}),
                Map.entry("io.hyperraft.transport.aeron.peer.AeronPeerTransport", new String[] {"send", "sendEncoded", "poll", "offer"}),
                Map.entry("io.hyperraft.transport.aeron.peer.AeronPeerOutbound", new String[] {
                        "send", "sendEncoded", "drain", "attempt"}),
                Map.entry("io.hyperraft.transport.aeron.peer.AeronPeerDuty", new String[] {"poll", "drain", "admit"}),
                Map.entry("io.hyperraft.transport.aeron.peer.AeronFrameSender", new String[] {
                        "trySend", "claim", "offer"}),
                Map.entry("io.hyperraft.transport.aeron.peer.DirectFramePool", new String[] {"acquire"}),
                Map.entry("io.hyperraft.runtime.replica.ReplicaStorage", new String[] {
                        "submitAppend", "submit", "submitCommit", "complete", "completeBatch", "beginTurn", "finishTurn"}),
                Map.entry("io.hyperraft.runtime.replica.OrderedStorageQueue", new String[] {
                        "submit", "beginOwnerBatch", "finishOwnerBatch", "completed", "take", "consume", "yieldWorker"}),
                Map.entry("io.hyperraft.runtime.replica.StorageWrite$Commit", new String[] {"execute", "merge"}),
                Map.entry("io.hyperraft.runtime.replica.StorageWrite$Append", new String[] {"execute", "merge"}),
                Map.entry("io.hyperraft.runtime.replica.StorageWrite$CommitBatch", new String[] {"execute", "merge"}),
                Map.entry("io.hyperraft.runtime.replica.StorageWrite$AppendCommit", new String[] {"execute", "merge"}),
                Map.entry("io.hyperraft.runtime.replica.LeaderReplicationFlow", new String[] {
                        "prepareAppend", "sendAppend", "advanceCommit", "appendDurable", "flushProgress", "finishTurn",
                        "sealTurnIntentions", "pumpReadyPeers", "acceptedReplication"}),
                Map.entry("io.hyperraft.runtime.replica.AcceptedLeaderLog", new String[] {"accept", "durable", "next"}),
                Map.entry("io.hyperraft.runtime.replica.LeaderProgressBatch", new String[] {"flush", "finish"}),
                Map.entry("io.hyperraft.runtime.replica.PendingDurableAcknowledgements", new String[] {"retain", "promote", "nextIndex"}),
                Map.entry("io.hyperraft.runtime.peer.RaftPeerCodec", new String[] {"encode", "prepareReplication"}),
                Map.entry("io.hyperraft.runtime.peer.ReplicationEncoding", new String[] {"writeTo"}),
                Map.entry("io.hyperraft.runtime.replica.ReplicaPeerChannel", new String[] {"replicate"}),
                Map.entry("io.hyperraft.storage.log.FileLogStorage", new String[] {"append", "publish", "commit", "replaceSuffix"}),
                Map.entry("io.hyperraft.storage.log.LogSegment", new String[] {"append"}),
                Map.entry("io.hyperraft.storage.log.ActiveSegmentWriter", new String[] {"append", "writeChunk", "bind", "close"}),
                Map.entry("io.hyperraft.storage.log.LogMetadataJournal", new String[] {
                        "publish", "validateProgress", "force", "checkpoint", "checkpointFile", "openChannel", "close"}),
                Map.entry("io.hyperraft.storage.log.LogMetadataJournalCodec", new String[] {
                        "encodeUpdate", "encodeUpdateInto", "encodeCheckpoint", "checked"}),
                Map.entry("io.hyperraft.storage.log.LogRecordCodec", new String[] {"encode", "encodeInto", "encodedLength"}),
                Map.entry("io.hyperraft.storage.log.LogWriteBuffers", new String[] {"acquire", "release"}),
                Map.entry("io.hyperraft.storage.log.LogWriteBuffers$Lease", new String[] {"close"}),
                Map.entry("io.hyperraft.storage.log.DurableLogMetadata", new String[] {"save"}),
                Map.entry("io.hyperraft.storage.file.AtomicStorageFile", new String[] {"replace"}),
                Map.entry("io.hyperraft.storage.file.DurableFileIo$1", new String[] {"write", "force"}),
                Map.entry("com.alipay.sofa.jraft.core.NodeImpl", new String[] {"apply", "executeApplyingTasks"}),
                Map.entry("com.alipay.sofa.jraft.storage.impl.LogManagerImpl", new String[] {"appendEntries", "checkAndResolveConflict", "setDiskId"}),
                Map.entry("com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage", new String[] {"appendEntries", "executeBatch", "addDataBatch"}),
                Map.entry("org.rocksdb.RocksDB", new String[] {"write"}),
                Map.entry("com.alipay.sofa.jraft.core.Replicator", new String[] {"sendEntries", "fillCommonFields", "onAppendEntriesReturned"}),
                Map.entry("com.alipay.sofa.jraft.core.BallotBox", new String[] {"commitAt"}),
                Map.entry("com.alipay.sofa.jraft.core.FSMCallerImpl", new String[] {"onCommitted", "doCommitted"}));
        // Synthetic lambda bodies are part of the finite selected methods below.
        // Keep AgentBuilder's type exclusions (including bootstrap classes) intact.
        AgentBuilder builder = new AgentBuilder.Default(new ByteBuddy().ignore(none())).disableClassFormatChanges()
                .with(AgentBuilder.Listener.StreamWriting.toSystemError().withErrorsOnly());
        for (var target : targets.entrySet()) {
            builder = builder.type(named(target.getKey())).transform((b, t, l, m, d) -> b.visit(
                    Advice.to(Call.class).on(isMethod().and(not(isAbstract())).and(not(isNative()))
                            .and(not(isBridge())).and(namedOneOf(target.getValue()).or(nameStartsWith("lambda$"))))));
        }
        builder.installOn(instrumentation);
    }

    public static class Call {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static AtomicWriteProbe.Sample enter(@Advice.Origin("#t.#m") String method,
                                                   @Advice.Origin("#d") String descriptor) {
            return AtomicWriteProbe.begin(method, descriptor);
        }

        @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Advice.Enter AtomicWriteProbe.Sample sample,
                                @Advice.Thrown Throwable failure) {
            AtomicWriteProbe.finish(sample, failure);
        }
    }
}
