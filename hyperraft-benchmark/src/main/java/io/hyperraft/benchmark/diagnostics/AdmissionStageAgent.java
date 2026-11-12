package io.hyperraft.benchmark.diagnostics;

import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;

import java.lang.instrument.Instrumentation;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.List;

import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

/**
 * Records request admission boundaries without retaining requests or changing work.
 *
 * <p>Server entry is outside the inbox monitor. Mailbox offer and extraction run
 * under the owning inbox monitor. The legacy marker includes drain and per-request
 * observation; schema v2 separately captures one timestamp before the batch's
 * observation loop. Neither span is exclusively lock wait or CPU time.
 * The common benchmark harness applies both boundaries to all source controls.
 */
public final class AdmissionStageAgent {
    /**
     * Caches metadata per loaded request class without retaining request instances
     * or keeping an obsolete runtime class loader alive.
     */
    private static final ClassValue<Method> PAYLOAD_ACCESSORS = new ClassValue<>() {
        @Override
        protected Method computeValue(Class<?> type) {
            try {
                Method accessor = type.getDeclaredMethod("payload");
                accessor.setAccessible(true);
                return accessor;
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("incompatible append observation", failure);
            }
        }
    };

    private AdmissionStageAgent() {}

    /**
     * Installs opt-in advice before any Replica runtime classes are loaded.
     */
    public static void install(Instrumentation instrumentation) {
        new AgentBuilder.Default()
                .disableClassFormatChanges()
                .with(AgentBuilder.Listener.StreamWriting.toSystemError().withErrorsOnly())
                .type(named("io.hyperraft.runtime.replica.ReplicaAgent"))
                .transform((builder, type, loader, module, domain) -> builder.visit(
                        Advice.to(Submit.class).on(named("append").and(takesArguments(3)))))
                .type(named("io.hyperraft.runtime.replica.AppendMailbox"))
                .transform((builder, type, loader, module, domain) -> builder
                        .visit(Advice.to(Offer.class).on(named("offer").and(takesArguments(1))))
                        .visit(Advice.to(Drain.class).on(named("drain").and(takesArguments(
                                type.getDeclaredMethods().filter(named("drain")
                                        .and(takesArguments(1))).isEmpty() ? 0 : 1)))))
                .installOn(instrumentation);
    }

    /**
     * Emits one scalar identity; any inaccessible shape invalidates the trace.
     */
    public static void request(String stage, Object request) {
        request(stage, request, 0);
    }

    private static void request(String stage, Object request, long batchDrainedAt) {
        if (!AccountStageTrace.enabled()) {
            return;
        }
        try {
            Method payload = PAYLOAD_ACCESSORS.get(request.getClass());
            point(stage, (byte[]) payload.invoke(request), batchDrainedAt);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            AccountStageTrace.emit("ADMISSION_PROBE_FAILED", "", 0, 0, 0, 0, 0);
        }
    }

    /**
     * Captures only measured account writes; no protocol state authorizes progress.
     */
    public static void point(String stage, byte[] payload) {
        point(stage, payload, 0);
    }

    private static void point(String stage, byte[] payload, long batchDrainedAt) {
        if (AccountStageTrace.enabled()) {
            long id = AccountStageTrace.request(ByteBuffer.wrap(payload));
            if (id > 0) {
                long now = System.nanoTime();
                AccountStageTrace.admission(stage, id, now, batchDrainedAt);
            }
        }
    }

    /**
     * Emits the original per-request markers with one shared drain-return time.
     *
     * <p>Callers capture {@code batchDrainedAt} before invoking this method so
     * reflection, identity decoding and event publication cannot shift the new
     * boundary for later requests in the same batch.
     */
    public static void batchDrained(List<?> requests, long batchDrainedAt) {
        for (Object request : requests) {
            request("MAILBOX_DRAIN", request, batchDrainedAt);
        }
    }

    public static class Submit {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static void enter(@Advice.Argument(0) byte[] payload) {
            AdmissionStageAgent.point("SERVER_SUBMIT", payload);
        }
    }

    public static class Offer {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static void enter(@Advice.Argument(0) Object request) {
            AdmissionStageAgent.request("MAILBOX_OFFER", request);
        }
    }

    public static class Drain {
        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.Return List<?> requests) {
            long batchDrainedAt = System.nanoTime();
            AdmissionStageAgent.batchDrained(requests, batchDrainedAt);
        }
    }
}
