package dev.omatheusmesmo.qlawkus.messaging;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.PreModelHandlers;
import dev.omatheusmesmo.qlawkus.agent.SideQuestion;
import dev.omatheusmesmo.qlawkus.agent.ToolProgress;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskStatusService;
import dev.omatheusmesmo.qlawkus.attachment.AttachmentChat;
import dev.omatheusmesmo.qlawkus.attachment.AttachmentRejected;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.messaging.approval.ApprovalCommands;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.crew.CrewCommands;
import dev.omatheusmesmo.qlawkus.messaging.permission.PermissionCommands;
import dev.omatheusmesmo.qlawkus.messaging.permission.PermissionControlCards;
import dev.omatheusmesmo.qlawkus.messaging.progress.ToolProgressSettings;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionCommands;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionControlCards;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;

/** What the owner's message is answered with when it needs no turn of the agent: commands, live status and files. */
@ApplicationScoped
class MessagingCommands {

    private static final String OWNER_ONLY = "Only the owner can use commands here.";

    private final PreModelHandlers preModelHandlers;
    private final ConversationLifecycle conversationLifecycle;
    private final TaskStatusService taskStatus;
    private final SideQuestion sideQuestion;
    private final SessionCommands sessionCommands;
    private final SessionControlCards sessionControlCards;
    private final Instance<AttachmentChat> attachmentChat;
    private final ToolProgressSettings toolProgress;
    private final ApprovalCommands approvalCommands;
    private final PermissionCommands permissionCommands;
    private final PermissionControlCards permissionControlCards;
    private final CrewCommands crewCommands;
    private final MessagingAuthService authService;
    private final ProviderRegistry providerRegistry;
    private final MessagingReplies replies;

    @Inject
    MessagingCommands(PreModelHandlers preModelHandlers, ConversationLifecycle conversationLifecycle,
            TaskStatusService taskStatus, SideQuestion sideQuestion, SessionCommands sessionCommands,
            SessionControlCards sessionControlCards, Instance<AttachmentChat> attachmentChat, ToolProgressSettings toolProgress,
            ApprovalCommands approvalCommands, PermissionCommands permissionCommands,
            PermissionControlCards permissionControlCards, CrewCommands crewCommands, MessagingAuthService authService,
            ProviderRegistry providerRegistry, MessagingReplies replies) {
        this.preModelHandlers = preModelHandlers;
        this.conversationLifecycle = conversationLifecycle;
        this.taskStatus = taskStatus;
        this.sideQuestion = sideQuestion;
        this.sessionCommands = sessionCommands;
        this.sessionControlCards = sessionControlCards;
        this.attachmentChat = attachmentChat;
        this.toolProgress = toolProgress;
        this.approvalCommands = approvalCommands;
        this.permissionCommands = permissionCommands;
        this.permissionControlCards = permissionControlCards;
        this.crewCommands = crewCommands;
        this.authService = authService;
        this.providerRegistry = providerRegistry;
        this.replies = replies;
    }

    /**
     * The answer to a message that needs no turn of the agent, or empty when it needs one. The order is part of the
     * contract: a file is analyzed whatever its caption says, unless the caption is claimed by a step before it.
     * Someone other than the owner gets no command, and what they write under a question of a crew is a message like
     * any other.
     */
    Optional<Uni<TurnOutcome>> tryHandle(MessagingMessage message, String conversation) {
        if (authService.isGuest(message)) {
            return isCommand(message.text())
                    ? Optional.of(replies.sendReply(message, OWNER_ONLY, conversation))
                    : attachments(message, conversation);
        }
        return beforeSessions(message, conversation)
                .or(() -> sessionCommand(message, conversation))
                .or(() -> attachments(message, conversation))
                .or(() -> toolProgressOrApproval(message, conversation))
                .or(() -> permissionCommand(message, conversation))
                .or(() -> crewCommand(message, conversation));
    }

    /** Whether the text is meant for the program: every command starts with a slash, and a handler may claim more. */
    private boolean isCommand(String text) {
        return text != null && text.strip().startsWith("/") || preModelHandlers.claims(text);
    }

    /** Cycles the tool-progress mode of the message's chat, whose sender was already checked. */
    String cycleToolProgress(MessagingMessage message) {
        ToolProgress mode = toolProgress.cycle(ToolProgressSettings.key(message.providerId(), message.chatId()));
        return "Tool progress for this chat: " + mode.wireName();
    }

    private Optional<Uni<TurnOutcome>> beforeSessions(MessagingMessage message, String conversation) {
        if (preModelHandlers.claims(message.text())) {
            AgentDeliveryContext.Snapshot origin = new AgentDeliveryContext.Snapshot(conversation, message.providerId(),
                    message.chatId(), null, false, message.threadId());
            return replyFromWorker(message, conversation, () -> preModelHandlers.handle(message.text(), origin));
        }
        if (ConversationLifecycle.isResetCommand(message.text())) {
            return replyFromWorker(message, conversation, () -> conversationLifecycle.clear(conversation).reply());
        }
        Optional<String> status = taskStatus.tryAnswer(conversation, message.text());
        if (status.isPresent()) {
            return status.map(text -> replies.sendReply(message, text, conversation));
        }
        if (SideQuestion.claims(message.text())) {
            return replyFromWorker(message, conversation, () -> sideQuestion.reply(conversation, message.text()));
        }
        return Optional.empty();
    }

    private Optional<Uni<TurnOutcome>> sessionCommand(MessagingMessage message, String conversation) {
        String channel = message.providerId();
        String text = message.text();
        if (text == null || !SessionCommands.isCommand(text)) {
            return Optional.empty();
        }
        if (!SessionCommands.isSessionsTextList(text) && SessionCommands.isSessionsOverview(text)
                && supports(channel, ChannelCapabilities.Feature.BUTTONS)) {
            return cardsFromWorker(message, conversation, () -> sessionControlCards.overview(message));
        }
        return Optional.of(Uni.createFrom()
                .item(() -> sessionCommands.handle(message, authService::mayCommand))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .flatMap(reply -> replies.sendSessionCommandReply(channel, reply, conversation)));
    }

    private Optional<Uni<TurnOutcome>> attachments(MessagingMessage message, String conversation) {
        return message.attachments().isEmpty() ? Optional.empty() : Optional.of(analyzeAttachments(message, conversation));
    }

    private Optional<Uni<TurnOutcome>> toolProgressOrApproval(MessagingMessage message, String conversation) {
        if (ToolProgressSettings.isVerboseCommand(message.text())) {
            return Optional.of(replies.sendReply(message, cycleToolProgress(message), conversation));
        }
        if (ApprovalCommands.isCommand(message.text())) {
            return replyFromWorker(message, conversation,
                    () -> approvalCommands.handle(message, authService::mayCommand));
        }
        return Optional.empty();
    }

    private Optional<Uni<TurnOutcome>> permissionCommand(MessagingMessage message, String conversation) {
        if (!PermissionCommands.isCommand(message.text())) {
            return Optional.empty();
        }
        if (PermissionCommands.isOverviewCommand(message.text())
                && supports(message.providerId(), ChannelCapabilities.Feature.PERMISSION_BUTTONS)) {
            return cardsFromWorker(message, conversation, permissionControlCards::overview);
        }
        return replyFromWorker(message, conversation,
                () -> permissionCommands.handle(message, authService::mayCommand));
    }

    private Optional<Uni<TurnOutcome>> crewCommand(MessagingMessage message, String conversation) {
        if (CrewCommands.isCommand(message.text())) {
            return replyFromWorker(message, conversation, () -> crewCommands.handle(message, authService::mayCommand));
        }
        Optional<String> answer = message.replyToMessageId() != null
                ? crewCommands.tryHandleReply(message, authService::mayCommand)
                : crewCommands.tryHandleThreadAnswer(message, authService::mayCommand);
        return answer.map(text -> replies.sendReply(message, text, conversation));
    }

    private Optional<Uni<TurnOutcome>> replyFromWorker(MessagingMessage message, String conversation,
            Supplier<String> answer) {
        return Optional.of(Uni.createFrom().item(answer)
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .flatMap(reply -> replies.sendReply(message, reply, conversation)));
    }

    private Optional<Uni<TurnOutcome>> cardsFromWorker(MessagingMessage message, String conversation,
            Supplier<List<MessageCard>> overview) {
        return Optional.of(Uni.createFrom().item(overview)
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .flatMap(cards -> replies.sendOverviewCards(message.providerId(), message, cards, conversation))
                .replaceWith(TurnOutcome.ANSWERED));
    }

    private Uni<TurnOutcome> analyzeAttachments(MessagingMessage message, String conversation) {
        if (!attachmentChat.isResolvable()) {
            return replies.sendReply(message,
                    "Attachment analysis is unavailable in this distribution.", conversation);
        }
        return Uni.createFrom().item(() -> attachmentChat.get().answer(message.text(), message.attachments()))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .onFailure(AttachmentRejected.class).recoverWithItem(Throwable::getMessage)
                .flatMap(reply -> replies.sendReply(message, reply, conversation));
    }

    private boolean supports(String providerId, ChannelCapabilities.Feature feature) {
        return providerRegistry.capabilitiesOf(providerId).supports(feature);
    }
}
