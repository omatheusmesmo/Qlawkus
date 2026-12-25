package dev.omatheusmesmo.qlawkus.messaging;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import jakarta.enterprise.inject.Instance;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.agent.PreModelHandlers;
import dev.omatheusmesmo.qlawkus.agent.ToolProgress;
import dev.omatheusmesmo.qlawkus.attachment.AttachmentChat;
import dev.omatheusmesmo.qlawkus.attachment.ChatAttachment;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.cognition.VoiceResponsePreference;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.logging.MessagingLogCapture;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressRouter;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressSettings;
import dev.omatheusmesmo.qlawkus.session.DefaultSessionResolver;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import io.smallrye.mutiny.Uni;

class MessagingOrchestratorPreModelTest {

    private static final String PLANTED_CODE = "4/0AQSTgQE-planted-authorization-code";
    private static final String ADDRESS = "http://localhost:8742/api/google/oauth/callback?code=" + PLANTED_CODE
            + "&state=abc&scope=email";

    private MessagingOrchestrator orchestrator;
    private AgentService agentService;
    private AgentRunner agentRunner;
    private AttachmentChat attachmentChat;
    private ConversationLifecycle lifecycle;
    private NotificationService notifications;
    private PreModelHandlers preModel;

    @BeforeEach
    void setUp() {
        orchestrator = new MessagingOrchestrator();
        agentService = mock(AgentService.class);
        agentRunner = mock(AgentRunner.class);
        attachmentChat = mock(AttachmentChat.class);
        lifecycle = mock(ConversationLifecycle.class);
        notifications = mock(NotificationService.class);
        preModel = mock(PreModelHandlers.class);
        MessagingAuthService auth = mock(MessagingAuthService.class);
        when(auth.isAuthorized(any())).thenReturn(true);
        when(notifications.sendTracked(any(), any(), any(), any()))
                .thenReturn(Uni.createFrom().item(new NotificationService.DeliveryReport(
                        NotificationService.DeliveryStatus.SENT, 1, 1, null, null)));

        AgentConfig agentConfig = mock(AgentConfig.class);
        AgentConfig.SharedContext shared = mock(AgentConfig.SharedContext.class);
        when(shared.enabled()).thenReturn(true);
        when(agentConfig.sharedContext()).thenReturn(shared);

        orchestrator.agentService = agentService;
        orchestrator.preModelHandlers = preModel;
        orchestrator.authService = auth;
        orchestrator.voicePreference = mock(VoiceResponsePreference.class);
        orchestrator.notificationService = notifications;
        orchestrator.conversationLifecycle = lifecycle;
        orchestrator.ownerChats = mock(OwnerChatDirectory.class);
        orchestrator.sessions = new DefaultSessionResolver(mock(SessionStore.class), agentConfig);
        orchestrator.sessionCommands = mock(dev.omatheusmesmo.qlawkus.messaging.session.SessionCommands.class);
        orchestrator.sessionControlCards = mock(dev.omatheusmesmo.qlawkus.messaging.session.SessionControlCards.class);
        orchestrator.sessionCompaction = new dev.omatheusmesmo.qlawkus.session.SessionCompactionTracker();
        orchestrator.progressRouter = new ToolProgressRouter();
        orchestrator.toolProgress = mock(ToolProgressSettings.class);
        when(orchestrator.toolProgress.modeFor(any())).thenReturn(ToolProgress.OFF);
        orchestrator.providerRegistry = mock(ProviderRegistry.class);

        @SuppressWarnings("unchecked")
        Instance<AgentDeliveryContext> delivery = mock(Instance.class);
        when(delivery.isUnsatisfied()).thenReturn(true);
        orchestrator.deliveryContextInstance = delivery;

        @SuppressWarnings("unchecked")
        Instance<AgentRunner> runners = mock(Instance.class);
        when(runners.isUnsatisfied()).thenReturn(false);
        when(runners.get()).thenReturn(agentRunner);
        orchestrator.agentRunnerInstance = runners;

        @SuppressWarnings("unchecked")
        Instance<AttachmentChat> attachments = mock(Instance.class);
        when(attachments.isResolvable()).thenReturn(true);
        when(attachments.get()).thenReturn(attachmentChat);
        orchestrator.attachmentChat = attachments;
    }

    @Test
    void aClaimedMessageIsAnsweredByTheHandlerAndNeverReachesTheModelTheHistoryOrTheLogs() {
        when(preModel.claims(ADDRESS)).thenReturn(true);
        when(preModel.handle(ADDRESS)).thenReturn("Google is authorized.");

        try (MessagingLogCapture logs = new MessagingLogCapture()) {
            orchestrator.process(MessagingMessage.text("telegram", "chat-9", "user-1", ADDRESS))
                    .await().indefinitely();

            verifyNoInteractions(agentService, agentRunner, lifecycle);
            verify(notifications).sendTracked(eq("telegram"), eq("chat-9"), eq("Google is authorized."), any());
            assertTrue(logs.lines().stream().noneMatch(line -> line.message().contains(PLANTED_CODE)),
                    () -> "the code reached a log line: " + logs.lines());
        }
    }

    @Test
    void anAttachmentCaptionThatIsClaimedNeverReachesTheAttachmentModelEither() {
        when(preModel.claims(ADDRESS)).thenReturn(true);
        when(preModel.handle(ADDRESS)).thenReturn("Google is authorized.");
        ChatAttachment attachment = new ChatAttachment("image/png", 1L, () -> new byte[] { 1 });
        MessagingMessage message = new MessagingMessage("telegram", "chat-9", "user-1", ADDRESS,
                Optional.empty(), List.of(attachment));

        orchestrator.process(message).await().indefinitely();

        verifyNoInteractions(attachmentChat, agentService, agentRunner);
        verify(notifications).sendTracked(eq("telegram"), eq("chat-9"), eq("Google is authorized."), any());
    }

    @Test
    void aMessageNobodyClaimsStillGoesToTheModel() {
        when(preModel.claims(anyString())).thenReturn(false);
        when(agentRunner.chat(anyString(), eq("hello"))).thenReturn("hi");

        orchestrator.process(MessagingMessage.text("telegram", "chat-9", "user-1", "hello"))
                .await().indefinitely();

        verify(agentRunner).chat(anyString(), eq("hello"));
        verify(preModel, never()).handle(any());
    }

    @Test
    void anUnauthorizedSenderIsRefusedBeforeAnyHandlerSeesTheText() {
        MessagingAuthService auth = mock(MessagingAuthService.class);
        when(auth.isAuthorized(any())).thenReturn(false);
        orchestrator.authService = auth;

        orchestrator.process(MessagingMessage.text("telegram", "chat-9", "stranger", ADDRESS))
                .await().indefinitely();

        verifyNoInteractions(preModel, agentService, agentRunner);
    }
}
