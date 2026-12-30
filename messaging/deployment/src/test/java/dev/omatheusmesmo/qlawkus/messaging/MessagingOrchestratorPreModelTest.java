package dev.omatheusmesmo.qlawkus.messaging;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.agent.PreModelHandlers;
import dev.omatheusmesmo.qlawkus.agent.TurnReply;
import dev.omatheusmesmo.qlawkus.attachment.AttachmentChat;
import dev.omatheusmesmo.qlawkus.attachment.ChatAttachment;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.logging.MessagingLogCapture;

class MessagingOrchestratorPreModelTest {

    private static final String PLANTED_CODE = "4/0AQSTgQE-planted-authorization-code";
    private static final String ADDRESS = "http://localhost:8742/api/google/oauth/callback?code=" + PLANTED_CODE
            + "&state=abc&scope=email";

    private OrchestratorFixture orchestrator;
    private AgentService agentService;
    private AgentRunner agentRunner;
    private AttachmentChat attachmentChat;
    private ConversationLifecycle lifecycle;
    private NotificationService notifications;
    private PreModelHandlers preModel;

    @BeforeEach
    void setUp() {
        orchestrator = new OrchestratorFixture();
        agentService = orchestrator.agentService;
        agentRunner = mock(AgentRunner.class);
        attachmentChat = mock(AttachmentChat.class);
        lifecycle = orchestrator.conversationLifecycle;
        notifications = orchestrator.notificationService;
        preModel = orchestrator.preModelHandlers;
        orchestrator.agentRunnerInstance = OrchestratorFixture.instanceOf(agentRunner);
        orchestrator.attachmentChat = OrchestratorFixture.instanceOf(attachmentChat);
    }

    @Test
    void aClaimedMessageIsAnsweredByTheHandlerAndNeverReachesTheModelTheHistoryOrTheLogs() {
        when(preModel.claims(ADDRESS)).thenReturn(true);
        when(preModel.handle(eq(ADDRESS), any())).thenReturn("Google is authorized.");

        try (MessagingLogCapture logs = new MessagingLogCapture()) {
            orchestrator.process(MessagingMessage.text("telegram", "chat-9", "user-1", ADDRESS))
                    .await().indefinitely();

            verifyNoInteractions(agentService, agentRunner, lifecycle);
            verify(preModel).handle(eq(ADDRESS), argThat(origin -> origin.memoryId() != null
                    && "telegram".equals(origin.providerId()) && "chat-9".equals(origin.chatId()) && !origin.unattended()));
            verify(notifications).sendTracked(eq("telegram"), eq("chat-9"), eq("Google is authorized."), any());
            assertTrue(logs.lines().stream().noneMatch(line -> line.message().contains(PLANTED_CODE)),
                    () -> "the code reached a log line: " + logs.lines());
        }
    }

    @Test
    void anAttachmentCaptionThatIsClaimedNeverReachesTheAttachmentModelEither() {
        when(preModel.claims(ADDRESS)).thenReturn(true);
        when(preModel.handle(eq(ADDRESS), any())).thenReturn("Google is authorized.");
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
        when(agentRunner.reply(anyString(), eq("hello"))).thenReturn(TurnReply.notice("hi"));

        orchestrator.process(MessagingMessage.text("telegram", "chat-9", "user-1", "hello"))
                .await().indefinitely();

        verify(agentRunner).reply(anyString(), eq("hello"));
        verify(preModel, never()).handle(any(), any());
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
