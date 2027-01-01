package dev.omatheusmesmo.qlawkus.messaging;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import jakarta.enterprise.inject.Instance;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate;
import dev.omatheusmesmo.qlawkus.agent.PreModelHandlers;
import dev.omatheusmesmo.qlawkus.agent.ReplyLanguageResolver;
import dev.omatheusmesmo.qlawkus.agent.SideQuestion;
import dev.omatheusmesmo.qlawkus.agent.ToolProgress;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskStatusService;
import dev.omatheusmesmo.qlawkus.agent.ledger.VerificationNotice;
import dev.omatheusmesmo.qlawkus.attachment.AttachmentChat;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.cognition.VoiceResponsePreference;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.messaging.approval.ApprovalCommands;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.crew.CrewCommands;
import dev.omatheusmesmo.qlawkus.messaging.feedback.ReplyMarks;
import dev.omatheusmesmo.qlawkus.messaging.feedback.ReplyReaction;
import dev.omatheusmesmo.qlawkus.messaging.permission.PermissionCommands;
import dev.omatheusmesmo.qlawkus.messaging.permission.PermissionControlCards;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressRouter;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressSettings;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionCommands;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionControlCards;
import dev.omatheusmesmo.qlawkus.messaging.transcription.VoiceTranscriptionService;
import dev.omatheusmesmo.qlawkus.messaging.tts.TtsConfig;
import dev.omatheusmesmo.qlawkus.messaging.tts.TtsRouter;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.session.DefaultSessionResolver;
import dev.omatheusmesmo.qlawkus.session.SessionCompactionTracker;
import dev.omatheusmesmo.qlawkus.session.SessionResolver;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import io.smallrye.mutiny.Uni;

/**
 * The collaborators of a {@link MessagingOrchestrator}, all replaceable at any point of a test: every call goes to an
 * orchestrator put together from what the fields hold at that moment. The state that outlives a message (the queue,
 * the compaction tracker) is a field too, so it is shared by those calls.
 */
final class OrchestratorFixture {

    AgentService agentService = mock(AgentService.class);
    Instance<AttachmentChat> attachmentChat = instanceOf(null);
    Instance<AgentRunner> agentRunnerInstance = instanceOf(null);
    Instance<AgentDeliveryContext> deliveryContextInstance = instanceOf(null);
    ProviderRegistry providerRegistry = mock(ProviderRegistry.class);
    ToolProgressSettings toolProgress = mock(ToolProgressSettings.class);
    ToolProgressRouter progressRouter = new ToolProgressRouter(name -> AccessClass.EXECUTE, null);
    MessagingAuthService authService = mock(MessagingAuthService.class);
    PreModelHandlers preModelHandlers = mock(PreModelHandlers.class);
    ApprovalCommands approvalCommands = mock(ApprovalCommands.class);
    PermissionCommands permissionCommands = mock(PermissionCommands.class);
    CrewCommands crewCommands = mock(CrewCommands.class);
    SessionCommands sessionCommands = mock(SessionCommands.class);
    SessionControlCards sessionControlCards = mock(SessionControlCards.class);
    SessionCompactionTracker sessionCompaction = new SessionCompactionTracker();
    PermissionControlCards permissionControlCards = mock(PermissionControlCards.class);
    NotificationService notificationService = mock(NotificationService.class);
    VoiceTranscriptionService transcriptionService = mock(VoiceTranscriptionService.class);
    TaskStatusService taskStatus = mock(TaskStatusService.class);
    VoiceResponsePreference voicePreference = mock(VoiceResponsePreference.class);
    ReplyLanguageResolver replyLanguages = mock(ReplyLanguageResolver.class);
    ConversationLifecycle conversationLifecycle = mock(ConversationLifecycle.class);
    ConversationTurnGate gate = new ConversationTurnGate();
    SideQuestion sideQuestion = mock(SideQuestion.class);
    TtsRouter ttsRouter = mock(TtsRouter.class);
    TtsConfig ttsConfig = mock(TtsConfig.class);
    SessionStore sessionStore = mock(SessionStore.class);
    SessionResolver sessions = new DefaultSessionResolver(sessionStore, sharedConversation());
    OwnerChatDirectory ownerChats = mock(OwnerChatDirectory.class);
    AgentMeters meters = mock(AgentMeters.class);
    ReplyMarks marks = mock(ReplyMarks.class);
    VerificationNotice verificationNotice = new VerificationNotice(mock(TaskLedgers.class), true);

    OrchestratorFixture() {
        when(authService.isAuthorized(any())).thenReturn(true);
        when(authService.mayCommand(any())).thenCallRealMethod();
        when(toolProgress.modeFor(any())).thenReturn(ToolProgress.OFF);
        when(ttsConfig.defaultLanguage()).thenReturn("en");
        when(notificationService.send(any(), any(), any(), any())).thenReturn(Uni.createFrom().voidItem());
        when(notificationService.sendTracked(any(), any(), any(), any())).thenReturn(sent());
        when(notificationService.sendTracked(any(), any(), any(), any(), any())).thenReturn(sent());
    }

    Uni<Void> process(MessagingMessage message) {
        return orchestrator().process(message);
    }

    Uni<TurnOutcome> answer(MessagingMessage message) {
        return orchestrator().answer(message);
    }

    String cycleToolProgress(MessagingMessage message) {
        return orchestrator().cycleToolProgress(message);
    }

    Uni<Void> react(ReplyReaction reaction) {
        return orchestrator().react(reaction);
    }

    static Uni<NotificationService.DeliveryReport> sent() {
        return Uni.createFrom().item(new NotificationService.DeliveryReport(
                NotificationService.DeliveryStatus.SENT, 1, 1, null, null));
    }

    /** An {@link Instance} that resolves to {@code bean}, or to nothing when it is null. */
    @SuppressWarnings("unchecked")
    static <T> Instance<T> instanceOf(T bean) {
        Instance<T> instance = mock(Instance.class);
        when(instance.isResolvable()).thenReturn(bean != null);
        when(instance.isUnsatisfied()).thenReturn(bean == null);
        when(instance.get()).thenReturn(bean);
        return instance;
    }

    private static AgentConfig sharedConversation() {
        AgentConfig config = mock(AgentConfig.class);
        AgentConfig.SharedContext shared = mock(AgentConfig.SharedContext.class);
        when(shared.enabled()).thenReturn(true);
        when(config.sharedContext()).thenReturn(shared);
        when(config.contextTtlMinutes()).thenReturn(60L);
        return config;
    }

    private MessagingOrchestrator orchestrator() {
        MessagingReplies replies = new MessagingReplies(notificationService, providerRegistry, ttsRouter, ttsConfig,
                replyLanguages, marks);
        MessagingCommands commands = new MessagingCommands(preModelHandlers, conversationLifecycle, taskStatus,
                sideQuestion, sessionCommands, sessionControlCards, attachmentChat, toolProgress, approvalCommands,
                permissionCommands, permissionControlCards, crewCommands, authService, providerRegistry, replies);
        MessagingAgentTurn agentTurn = new MessagingAgentTurn(authService, agentService, agentRunnerInstance,
                deliveryContextInstance,
                conversationLifecycle, sessionCompaction, transcriptionService, voicePreference, ttsRouter, toolProgress,
                progressRouter, providerRegistry, meters, replies, verificationNotice);
        return new MessagingOrchestrator(authService, ownerChats, sessions, gate, commands, agentTurn, replies);
    }
}
