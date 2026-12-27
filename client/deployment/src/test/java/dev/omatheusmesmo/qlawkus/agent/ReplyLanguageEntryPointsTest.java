package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.enterprise.event.Event;
import jakarta.interceptor.InvocationContext;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.agent.ledger.VerificationNotice;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.cognition.SoulEngine;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;

class ReplyLanguageEntryPointsTest {
    @Test
    void declarativeMessagingRunnerBindsTheSelectedLanguageWithoutChangingTheUserMessage() {
        QlawkusAgent agent = mock(QlawkusAgent.class);
        SoulEngine soulEngine = mock(SoulEngine.class);
        TaskLedgers ledgers = mock(TaskLedgers.class);
        var languages = new ReplyLanguageResolver(
                (message, hint, stable, choices, fallback) -> message.startsWith("como") ? "pt" : null,
                (message, previous) -> Optional.empty());
        AgentRunner runner = new AgentRunner(agent, soulEngine, null, null, languages,
                mock(ConversationLifecycle.class), ledgers, new VerificationNotice(ledgers, true));
        when(soulEngine.getSystemMessage("messaging"))
                .thenAnswer(ignored -> Optional.of(AgentTurn.current().replyStyle().systemContext()));
        when(agent.chat(eq("messaging"), anyString(), eq("como você está?"))).thenReturn("Bem.");
        assertEquals("Bem.", runner.chat("messaging", "como você está?"));
        assertEquals("pt", languages.settledLanguage("messaging"));
    }

    @Test
    void aCrewWorkerTurnIsNeverClassified() {
        AtomicInteger decisions = new AtomicInteger();
        QlawkusAgent agent = mock(QlawkusAgent.class);
        SoulEngine soulEngine = mock(SoulEngine.class);
        TaskLedgers ledgers = mock(TaskLedgers.class);
        AgentRunner runner = new AgentRunner(agent, soulEngine, null, null,
                new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
                    decisions.incrementAndGet();
                    return "pt";
                }, (message, previous) -> Optional.empty()), mock(ConversationLifecycle.class), ledgers,
                new VerificationNotice(ledgers, true));
        String worker = ConversationId.crew("0123456789abcdef", "fetch");
        when(soulEngine.getSystemMessage(worker)).thenReturn(Optional.empty());
        when(agent.chat(eq(worker), anyString(), eq("fetch the release notes"))).thenReturn("done");

        assertEquals("done", runner.chat(worker, "fetch the release notes"));
        assertEquals(0, decisions.get());
    }

    @Test
    void directSynchronousAiServiceCallsUseTheSameResolver() throws Exception {
        var languages = new ReplyLanguageResolver(
                (message, hint, stable, choices, fallback) -> message.equals("olá") ? "pt" : null,
                (message, previous) -> Optional.empty());
        AgentLogInterceptor interceptor = new AgentLogInterceptor(null, null, languages, mock(TaskLedgers.class));
        InvocationContext invocation = mock(InvocationContext.class);
        when(invocation.getMethod()).thenReturn(AgentService.class.getMethod("chatSync", String.class, String.class));
        when(invocation.getParameters()).thenReturn(new Object[] { "rest-sync", "olá" });
        when(invocation.proceed()).thenReturn("Oi.");
        assertEquals("Oi.", interceptor.logInvocation(invocation));
        assertEquals("pt", languages.settledLanguage("rest-sync"));
    }

    @Test
    void aWrittenStreamIsNotClassifiedAndAPreparedVoiceTurnOnlyOnce() {
        AtomicInteger decisions = new AtomicInteger();
        var resolver = new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> {
            decisions.incrementAndGet();
            return null;
        }, (message, previous) -> Optional.empty());
        AgentService agent = mock(AgentService.class);
        when(agent.chatEvents(anyString(), anyString())).thenReturn(Multi.createFrom().empty());
        @SuppressWarnings("unchecked")
        Event<ToolActivityEvent> activity = mock(Event.class);
        AgentStream stream = new AgentStream(agent, activity, mock(SecretRedactor.class),
                mock(AgentDeliveryContext.class), mock(StreamedToolContext.class), resolver,
                mock(ConversationLifecycle.class), mock(TaskLedgers.class), new TurnRegistry(),
                new VerificationNotice(mock(TaskLedgers.class), true));
        stream.stream("rest-stream", "olá").collect().asList().await().atMost(Duration.ofSeconds(2));
        assertEquals(0, decisions.get());
        AgentReplyStyle voice = resolver.resolve("voice", "olá", AgentReplyStyle.speech(null));
        stream.streamPrepared("voice", "olá", voice).collect().asList().await().atMost(Duration.ofSeconds(2));
        assertEquals(1, decisions.get());
    }

    @Test
    void stoppingAtPermitHandoffReleasesTheConversationWithoutClassifyingTheMessage() {
        TurnRegistry turns = new TurnRegistry();
        ConversationTurnGate gate = new ConversationTurnGate() {
            @Override
            Uni<Permit> acquire(String id, Runnable onQueued, CompletionStage<?> stop) {
                return super.acquire(id, onQueued, stop).invoke(permit -> {
                    if (permit != null && permit.queued()) {
                        turns.cancel("second");
                    }
                });
            }
        };
        var resolver = mock(ReplyLanguageResolver.class);
        var agent = mock(AgentService.class);
        AgentStream stream = new AgentStream(agent, null, null, new AgentDeliveryContext(), null, resolver,
                null, null, turns, null, gate);
        var first = gate.acquire("chat").await().atMost(Duration.ofSeconds(2));
        var origin = new AgentDeliveryContext.Snapshot("chat", "rest", null);
        var queued = stream.stream("chat", "question", origin, "second").collect().asList().subscribeAsCompletionStage();
        first.release();

        assertEquals(List.of(new AgentEvent.Cancelled(0)), queued.orTimeout(2, TimeUnit.SECONDS).join());
        assertFalse(gate.busy("chat"));
        verifyNoInteractions(resolver, agent);
    }

    @Test
    void stoppingAfterTheSessionEventButBeforeSubscriptionSkipsLanguageResolution() {
        TurnRegistry turns = new TurnRegistry();
        var resolver = mock(ReplyLanguageResolver.class);
        var agent = mock(AgentService.class);
        AgentStream stream = new AgentStream(agent, null, null, new AgentDeliveryContext(), null, resolver,
                null, null, turns, null);
        var origin = new AgentDeliveryContext.Snapshot("chat", "rest", null);
        var reply = turns.track("turn", Multi.createFrom().deferred(() -> {
            assertTrue(turns.cancel("turn"));
            return stream.stream("chat", "question", origin, "turn");
        }));

        assertEquals(List.of(new AgentEvent.Cancelled(0)), reply.collect().asList().await().atMost(Duration.ofSeconds(2)));
        assertFalse(turns.cancel("turn"));
        verifyNoInteractions(resolver, agent);
    }

    @Test
    void everyEntryPointKeepsTheTextOfTheTurnForWorkThatStartsDuringIt() throws Exception {
        QlawkusAgent agent = mock(QlawkusAgent.class);
        SoulEngine soulEngine = mock(SoulEngine.class);
        TaskLedgers ledgers = mock(TaskLedgers.class);
        AgentRunner runner = new AgentRunner(agent, soulEngine, null, null,
                new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> null,
                        (message, previous) -> Optional.empty()),
                mock(ConversationLifecycle.class), ledgers, new VerificationNotice(ledgers, true));
        when(soulEngine.getSystemMessage("messaging")).thenReturn(Optional.empty());
        when(agent.chat(anyString(), anyString(), anyString()))
                .thenAnswer(ignored -> AgentTurn.forConversation("messaging").flatMap(AgentTurn::request).orElse("none"));
        assertEquals("check the release", runner.chat("messaging", "check the release"));
        assertTrue(AgentTurn.forConversation("messaging").isEmpty());

        AgentLogInterceptor interceptor = new AgentLogInterceptor(null, null,
                new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> null,
                        (message, previous) -> Optional.empty()),
                mock(TaskLedgers.class));
        InvocationContext invocation = mock(InvocationContext.class);
        when(invocation.getMethod()).thenReturn(AgentService.class.getMethod("chatSync", String.class, String.class));
        when(invocation.getParameters()).thenReturn(new Object[] { "rest-sync", "check the release" });
        when(invocation.proceed())
                .thenAnswer(ignored -> AgentTurn.forConversation("rest-sync").flatMap(AgentTurn::request).orElse("none"));
        assertEquals("check the release", interceptor.logInvocation(invocation));

        AgentService service = mock(AgentService.class);
        AtomicReference<String> seen = new AtomicReference<>("none");
        when(service.chatEvents(anyString(), anyString())).thenAnswer(ignored -> {
            seen.set(AgentTurn.forConversation("rest-stream").flatMap(AgentTurn::request).orElse("none"));
            return Multi.createFrom().empty();
        });
        @SuppressWarnings("unchecked")
        Event<ToolActivityEvent> activity = mock(Event.class);
        AgentStream stream = new AgentStream(service, activity, mock(SecretRedactor.class),
                mock(AgentDeliveryContext.class), mock(StreamedToolContext.class),
                new ReplyLanguageResolver((message, hint, stable, choices, fallback) -> null,
                        (message, previous) -> Optional.empty()),
                mock(ConversationLifecycle.class), mock(TaskLedgers.class), new TurnRegistry(),
                new VerificationNotice(mock(TaskLedgers.class), true));
        stream.stream("rest-stream", "check the release").collect().asList().await().atMost(Duration.ofSeconds(2));
        assertEquals("check the release", seen.get());
    }
}
