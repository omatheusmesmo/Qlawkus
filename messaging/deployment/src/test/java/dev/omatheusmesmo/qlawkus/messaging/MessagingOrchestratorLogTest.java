package dev.omatheusmesmo.qlawkus.messaging;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.logging.Level;
import java.util.regex.Pattern;

import jakarta.enterprise.inject.Instance;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import dev.langchain4j.exception.HttpException;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.PreModelHandlers;
import dev.omatheusmesmo.qlawkus.agent.ToolProgress;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.cognition.VoiceResponsePreference;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.logging.MessagingLogCapture;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressRouter;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressSettings;
import dev.omatheusmesmo.qlawkus.messaging.transcription.VoiceTranscriptionService;
import dev.omatheusmesmo.qlawkus.messaging.tts.TtsConfig;
import dev.omatheusmesmo.qlawkus.messaging.tts.TtsRouter;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.session.DefaultSessionResolver;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import io.smallrye.mutiny.Uni;

class MessagingOrchestratorLogTest {

    private static final Pattern ELAPSED = Pattern.compile("elapsedMs=\\d");

    private MessagingOrchestrator orchestrator;
    private AgentService agentService;
    private MessagingAuthService authService;
    private NotificationService notificationService;
    private VoiceTranscriptionService transcriptionService;

    @BeforeEach
    void setUp() {
        orchestrator = new MessagingOrchestrator();
        agentService = Mockito.mock(AgentService.class);
        authService = Mockito.mock(MessagingAuthService.class);
        notificationService = Mockito.mock(NotificationService.class);
        transcriptionService = Mockito.mock(VoiceTranscriptionService.class);
        VoiceResponsePreference voicePreference = Mockito.mock(VoiceResponsePreference.class);
        ConversationLifecycle conversationLifecycle = Mockito.mock(ConversationLifecycle.class);

        orchestrator.agentService = agentService;
        orchestrator.preModelHandlers = Mockito.mock(PreModelHandlers.class);
        orchestrator.authService = authService;
        orchestrator.notificationService = notificationService;
        orchestrator.transcriptionService = transcriptionService;
        orchestrator.voicePreference = voicePreference;
        orchestrator.conversationLifecycle = conversationLifecycle;
        orchestrator.ownerChats = Mockito.mock(OwnerChatDirectory.class);
        orchestrator.ttsRouter = Mockito.mock(TtsRouter.class);
        orchestrator.progressRouter = new ToolProgressRouter();
        orchestrator.meters = Mockito.mock(AgentMeters.class);
        orchestrator.providerRegistry = Mockito.mock(ProviderRegistry.class);

        ToolProgressSettings toolProgress = Mockito.mock(ToolProgressSettings.class);
        when(toolProgress.modeFor(anyString())).thenReturn(ToolProgress.OFF);
        orchestrator.toolProgress = toolProgress;

        TtsConfig ttsConfig = Mockito.mock(TtsConfig.class);
        when(ttsConfig.defaultLanguage()).thenReturn("en");
        orchestrator.ttsConfig = ttsConfig;

        AgentConfig agentConfig = Mockito.mock(AgentConfig.class);
        AgentConfig.SharedContext sharedContext = Mockito.mock(AgentConfig.SharedContext.class);
        when(sharedContext.enabled()).thenReturn(true);
        when(agentConfig.sharedContext()).thenReturn(sharedContext);
        when(agentConfig.contextTtlMinutes()).thenReturn(60L);
        orchestrator.sessions = new DefaultSessionResolver(Mockito.mock(SessionStore.class), agentConfig);
        orchestrator.sessionCommands = Mockito.mock(dev.omatheusmesmo.qlawkus.messaging.session.SessionCommands.class);
        orchestrator.sessionControlCards = Mockito.mock(dev.omatheusmesmo.qlawkus.messaging.session.SessionControlCards.class);
        orchestrator.sessionCompaction = new dev.omatheusmesmo.qlawkus.session.SessionCompactionTracker();

        @SuppressWarnings("unchecked")
        Instance<AgentDeliveryContext> deliveryContextInstance = Mockito.mock(Instance.class);
        when(deliveryContextInstance.isUnsatisfied()).thenReturn(true);
        orchestrator.deliveryContextInstance = deliveryContextInstance;

        @SuppressWarnings("unchecked")
        Instance<AgentRunner> agentRunnerInstance = Mockito.mock(Instance.class);
        when(agentRunnerInstance.isUnsatisfied()).thenReturn(true);
        orchestrator.agentRunnerInstance = agentRunnerInstance;

        when(notificationService.sendTracked(any(), any(), any(), any()))
                .thenReturn(Uni.createFrom().item(new NotificationService.DeliveryReport(
                        NotificationService.DeliveryStatus.SENT, 1, 1, null, null)));
        when(voicePreference.isRequested()).thenReturn(false);
        when(authService.isAuthorized(any())).thenReturn(true);
    }

    @Test
    void acceptedTextMessageLogsKindAndLengthWithChannelAndConversationAndNoText() {
        when(agentService.chatSync(any(), any())).thenReturn("ok");

        try (MessagingLogCapture logs = new MessagingLogCapture()) {
            orchestrator.process(MessagingMessage.text("telegram", "chat-in-1", "user-7", "secret question"))
                    .await().indefinitely();

            List<MessagingLogCapture.Line> accepted = logs.containing("Message accepted");
            assertEquals(1, accepted.size(), () -> "expected one accepted line, got " + logs.lines());
            String line = accepted.get(0).message();
            assertTrue(line.contains("provider=telegram"), line);
            assertTrue(line.contains("chatId=chat-in-1"), line);
            assertTrue(line.contains("userId=user-7"), line);
            assertTrue(line.contains("kind=text"), line);
            assertTrue(line.contains("length=15"), line);
            assertEquals("telegram", accepted.get(0).mdc().get("channel"));
            assertEquals(ConversationId.SHARED, accepted.get(0).mdc().get("conversation"));
            assertTrue(logs.lines().stream().noneMatch(l -> l.message().contains("secret question")),
                    () -> "message text reached a log line: " + logs.lines());
        }
    }

    @Test
    void rejectedSenderWarnsOnceWithProviderAndUserId() {
        when(authService.isAuthorized(any())).thenReturn(false);

        try (MessagingLogCapture logs = new MessagingLogCapture()) {
            orchestrator.process(MessagingMessage.text("discord", "chat-in-2", "intruder-9", "secret hello"))
                    .await().indefinitely();

            List<MessagingLogCapture.Line> rejected = logs.containing("Message rejected");
            assertEquals(1, rejected.size(), () -> "expected one rejection warning, got " + logs.lines());
            assertEquals(java.util.logging.Level.WARNING, rejected.get(0).level());
            assertTrue(rejected.get(0).message().contains("provider=discord"), rejected.get(0).message());
            assertTrue(rejected.get(0).message().contains("userId=intruder-9"), rejected.get(0).message());
            assertTrue(logs.containing("Message accepted").isEmpty());
            assertTrue(logs.lines().stream().noneMatch(l -> l.message().contains("secret hello")));
        }
    }

    @Test
    void aFailedAgentRunNamesItsCauseAndThatAgentServiceAnswersInstead() {
        failAgentRunWith(new RuntimeException("exceeded 10 sequential tool executions"));
        when(agentService.chatSync(any(), any())).thenReturn("fallback reply");

        try (MessagingLogCapture logs = new MessagingLogCapture()) {
            orchestrator.process(MessagingMessage.text("telegram", "chat-in-4", "user-4", "question"))
                    .await().indefinitely();

            List<MessagingLogCapture.Line> fallback = logs.containing("agent failed");
            assertEquals(1, fallback.size(), () -> "expected one fallback warning, got " + logs.lines());
            assertEquals(Level.WARNING, fallback.get(0).level());
            assertTrue(fallback.get(0).message().endsWith(
                    ": RuntimeException. Answering through AgentService instead."), fallback.get(0).message());
            assertFalse(fallback.get(0).message().contains("exceeded 10"), fallback.get(0).message());
        }
    }

    @Test
    void aModelRejectedKeyNamesTheHttpStatusAndTheKeyToCheck() {
        failAgentRunWith(new IllegalStateException(new HttpException(401, "Unauthorized")));
        when(agentService.chatSync(any(), any())).thenReturn("fallback reply");

        try (MessagingLogCapture logs = new MessagingLogCapture()) {
            orchestrator.process(MessagingMessage.text("telegram", "chat-in-9", "user-9", "question"))
                    .await().indefinitely();

            String line = logs.containing("agent failed").get(0).message();
            assertTrue(line.endsWith(": IllegalStateException, HTTP 401. Check LLM_API_KEY. "
                    + "Answering through AgentService instead."), line);
        }
    }

    @Test
    void aTurnStoppedAtTheCeilingWarnsWithTheLimitTheCountAndTheClassAndIsCounted() {
        AgentMeters meters = Mockito.mock(AgentMeters.class);
        orchestrator.meters = meters;
        orchestrator.progressRouter = new ToolProgressRouter(name -> AccessClass.UPDATE);
        AgentRunner runner = Mockito.mock(AgentRunner.class);
        when(runner.chat(anyString(), anyString())).thenAnswer(call -> {
            orchestrator.progressRouter.toolRequested(call.getArgument(0), "t1", "updateNote", "{}");
            orchestrator.progressRouter.toolRequested(call.getArgument(0), "t2", "updateNote", "{}");
            throw new RuntimeException("Something is wrong, exceeded 100 sequential tool executions");
        });
        @SuppressWarnings("unchecked")
        Instance<AgentRunner> runnerInstance = Mockito.mock(Instance.class);
        when(runnerInstance.isUnsatisfied()).thenReturn(false);
        when(runnerInstance.get()).thenReturn(runner);
        orchestrator.agentRunnerInstance = runnerInstance;

        try (MessagingLogCapture logs = new MessagingLogCapture()) {
            orchestrator.process(MessagingMessage.text("telegram", "chat-in-9", "user-9", "question"))
                    .await().indefinitely();

            List<MessagingLogCapture.Line> ceiling = logs.containing("turn stopped at the tool ceiling");
            assertEquals(1, ceiling.size(), () -> "expected one ceiling line, got " + logs.lines());
            assertEquals(Level.WARNING, ceiling.get(0).level());
            assertTrue(ceiling.get(0).message().endsWith("limit=100 tools=2 highestAccess=UPDATE"),
                    ceiling.get(0).message());
        }
        verify(meters).turnCeiling("UPDATE");
        verify(agentService, never()).chatSync(any(), any());
    }

    private void failAgentRunWith(RuntimeException failure) {
        AgentRunner runner = Mockito.mock(AgentRunner.class);
        when(runner.chat(anyString(), anyString())).thenThrow(failure);
        @SuppressWarnings("unchecked")
        Instance<AgentRunner> runnerInstance = Mockito.mock(Instance.class);
        when(runnerInstance.isUnsatisfied()).thenReturn(false);
        when(runnerInstance.get()).thenReturn(runner);
        orchestrator.agentRunnerInstance = runnerInstance;
    }

    @Test
    void transcribedVoiceLogsEngineBytesAndOutcomeButNotTheTranscript() {
        when(transcriptionService.transcribe(any())).thenReturn("secret transcript");
        when(transcriptionService.engine()).thenReturn("whisper");
        when(agentService.chatSync(any(), any())).thenReturn("ok");

        try (MessagingLogCapture logs = new MessagingLogCapture()) {
            orchestrator.process(MessagingMessage.audio("telegram", "chat-in-3", "user-3", new byte[] { 1, 2, 3 }))
                    .await().indefinitely();

            List<MessagingLogCapture.Line> transcribed = logs.containing("Voice transcribed");
            assertEquals(1, transcribed.size(), () -> "expected one transcription line, got " + logs.lines());
            String line = transcribed.get(0).message();
            assertTrue(line.contains("engine=whisper"), line);
            assertTrue(line.contains("audioBytes=3"), line);
            assertTrue(line.contains("outcome=ok"), line);
            assertTrue(ELAPSED.matcher(line).find(), line);
            assertEquals("telegram", transcribed.get(0).mdc().get("channel"));
            assertTrue(logs.lines().stream().noneMatch(l -> l.message().contains("secret transcript")),
                    () -> "transcript reached a log line: " + logs.lines());
            assertTrue(logs.containing("Message accepted").get(0).message().contains("kind=voice"));
        }
    }
}
