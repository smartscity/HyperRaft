package io.hyperraft.benchmark.diagnostics;

import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;

import java.lang.instrument.Instrumentation;
import java.nio.ByteBuffer;
import java.util.List;

import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

/**
 * Records request admission boundaries without retaining requests or changing work.
 *
 * <p>Server entry is outside the inbox monitor. Mailbox offer and extraction run
 * under the owning inbox monitor. Their difference is residence, not lock wait.
 * The common benchmark harness applies these observations to all source controls.
 */
public final class AdmissionStageAgent {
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
        try {
            var payload = request.getClass().getDeclaredMethod("payload");
            payload.setAccessible(true);
            point(stage, (byte[]) payload.invoke(request));
        } catch (ReflectiveOperationException | RuntimeException failure) {
            AccountStageTrace.emit("ADMISSION_PROBE_FAILED", "", 0, 0, 0, 0, 0);
        }
    }

    /**
     * Captures only measured account writes; no protocol state authorizes progress.
     */
    public static void point(String stage, byte[] payload) {
        if (AccountStageTrace.enabled()) {
            long id = AccountStageTrace.request(ByteBuffer.wrap(payload));
            if (id > 0) {
                long now = System.nanoTime();
                AccountStageTrace.emit(stage, "", id, 0, 0, now, now);
            }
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
            for (Object request : requests) {
                AdmissionStageAgent.request("MAILBOX_DRAIN", request);
            }
        }
    }
}
