package dev.omatheusmesmo.qlawkus.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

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
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.cognition.VoiceResponsePreference;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.crew.CrewInteraction;
import dev.omatheusmesmo.qlawkus.messaging.approval.ApprovalCommands;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.crew.CrewCommands;
import dev.omatheusmesmo.qlawkus.messaging.permission.PermissionCommands;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressRouter;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressSettings;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionCommands;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionControlCards;
import dev.omatheusmesmo.qlawkus.session.DefaultSessionResolver;
import dev.omatheusmesmo.qlawkus.session.SessionCompactionTracker;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import io.smallrye.mutiny.Uni;

class MessagingOrchestratorCrewTest {

    private static final String QID = "0123456789abcdef";
    private static final String CID = "fedcba9876543210";

    private MessagingOrchestrator orchestrator;
    private AgentService agentService;
    private AgentRunner agentRunner;
    private NotificationService notifications;
    private CrewInteraction crewInteraction;
    private MessagingAuthService auth;

    @BeforeEach
    void setUp() {
        orchestrator = new MessagingOrchestrator();
        agentService = mock(AgentService.class);
        agentRunner = mock(AgentRunner.class);
        notifications = mock(NotificationService.class);
        crewInteraction = mock(CrewInteraction.class);
        auth = mock(MessagingAuthService.class);
        when(auth.isAuthorized(any())).thenReturn(true);
        when(notifications.sendTracked(any(), any(), any(), any()))
                .thenReturn(Uni.createFrom().item(new NotificationService.DeliveryReport(
                        NotificationService.DeliveryStatus.SENT, 1, 1, null, null)));

        AgentConfig agentConfig = mock(AgentConfig.class);
        AgentConfig.SharedContext shared = mock(AgentConfig.SharedContext.class);
        when(shared.enabled()).thenReturn(true);
        when(agentConfig.sharedContext()).thenReturn(shared);

        orchestrator.agentService = agentService;
        orchestrator.preModelHandlers = mock(PreModelHandlers.class);
        orchestrator.approvalCommands = mock(ApprovalCommands.class);
        orchestrator.permissionCommands = mock(PermissionCommands.class);
        orchestrator.crewCommands = CrewCommands.withDirect(crewInteraction);
        orchestrator.authService = auth;
        orchestrator.voicePreference = mock(VoiceResponsePreference.class);
        orchestrator.notificationService = notifications;
        orchestrator.conversationLifecycle = mock(ConversationLifecycle.class);
        orchestrator.ownerChats = mock(OwnerChatDirectory.class);
        orchestrator.sessions = new DefaultSessionResolver(mock(SessionStore.class), agentConfig);
        orchestrator.sessionCommands = mock(SessionCommands.class);
        orchestrator.sessionControlCards = mock(SessionControlCards.class);
        orchestrator.sessionCompaction = new SessionCompactionTracker();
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
        when(attachments.isResolvable()).thenReturn(false);
        orchestrator.attachmentChat = attachments;
    }

    @Test
    void answerAndNoteAndQuestionRepliesNeverInvokeCoordinatorModel() {
        when(crewInteraction.answerQuestion(QID, "repo-a", "messaging:telegram:42"))
                .thenReturn(new CrewInteraction.Outcome(true, false, "Answered question " + QID + "."));
        when(crewInteraction.sendNote(CID, "skip archived", "messaging:telegram:42"))
                .thenReturn(new CrewInteraction.Outcome(true, false, "Note queued."));
        when(crewInteraction.answerQuestionByMessageRef("telegram", "chat-9", "501", "use staging",
                "messaging:telegram:42"))
                .thenReturn(Optional.of(new CrewInteraction.Outcome(true, false, "Answered question " + QID + ".")));

        assertEquals(TurnOutcome.ANSWERED, orchestrator.answer(
                MessagingMessage.text("telegram", "chat-9", "42", "/answer " + QID + " repo-a"))
                .await().indefinitely());
        assertEquals(TurnOutcome.ANSWERED, orchestrator.answer(
                MessagingMessage.text("telegram", "chat-9", "42", "/note " + CID + " skip archived"))
                .await().indefinitely());
        assertEquals(TurnOutcome.ANSWERED, orchestrator.answer(
                MessagingMessage.text("telegram", "chat-9", "42", "use staging").withReplyTo("501"))
                .await().indefinitely());

        verifyNoInteractions(agentRunner, agentService);
        verify(notifications, times(2)).sendTracked(eq("telegram"), eq("chat-9"), eq("Answered question " + QID + "."), any());
        verify(notifications).sendTracked(eq("telegram"), eq("chat-9"), eq("Note queued."), any());
    }

    @Test
    void plainNonReplyMessageWhileCrewRunsStillReachesCoordinator() {
        when(crewInteraction.answerQuestionByMessageRef(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(agentRunner.chat(anyString(), eq("what is the weather?"))).thenReturn("sunny");

        TurnOutcome outcome = orchestrator.answer(
                MessagingMessage.text("telegram", "chat-9", "42", "what is the weather?"))
                .await().indefinitely();

        assertEquals(TurnOutcome.ANSWERED, outcome);
        verify(agentRunner).chat(anyString(), eq("what is the weather?"));
    }

    @Test
    void aPlainMessageInACrewThreadAnswersThePendingQuestion() {
        when(crewInteraction.answerOnlyPendingQuestion(CID, "use staging", "messaging:discord:42"))
                .thenReturn(Optional.of(new CrewInteraction.Outcome(true, false, "Answered question " + QID + ".")));

        assertEquals(TurnOutcome.ANSWERED, orchestrator.answer(inCrewThread("use staging")).await().indefinitely());

        verifyNoInteractions(agentRunner, agentService);
        verify(notifications).sendTracked(eq("discord"), eq("thread-3"), eq("Answered question " + QID + "."), any());
    }

    @Test
    void aMessageInACrewThreadReachesTheCoordinatorWhenNoSingleQuestionIsWaiting() {
        when(crewInteraction.answerOnlyPendingQuestion(anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(agentRunner.chat(anyString(), anyString())).thenReturn("the second worker timed out");

        orchestrator.answer(inCrewThread("why did it fail?")).await().indefinitely();

        verify(agentRunner).chat(anyString(), anyString());
    }

    @Test
    void aReplyToSomethingElseInACrewThreadIsNotTakenAsTheAnswer() {
        when(crewInteraction.answerQuestionByMessageRef(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(agentRunner.chat(anyString(), anyString())).thenReturn("ok");

        orchestrator.answer(inCrewThread("about that line").withReplyTo("900")).await().indefinitely();

        verify(crewInteraction, never()).answerOnlyPendingQuestion(anyString(), anyString(), anyString());
        verify(agentRunner).chat(anyString(), anyString());
    }

    private static MessagingMessage inCrewThread(String text) {
        return MessagingMessage.text("discord", "chat-9", "42", text).inCrewThread("thread-3", CID, "crew context");
    }

    @Test
    void nonOwnerReplyToQuestionMessageIsIgnoredAndDoesNotReachInteractionOrModel() {
        when(auth.isAuthorized(any())).thenReturn(false);

        TurnOutcome outcome = orchestrator.answer(
                MessagingMessage.text("telegram", "chat-9", "666", "hijack").withReplyTo("501"))
                .await().indefinitely();

        assertEquals(TurnOutcome.IGNORED, outcome);
        verifyNoInteractions(crewInteraction, agentRunner, agentService);
    }
}
