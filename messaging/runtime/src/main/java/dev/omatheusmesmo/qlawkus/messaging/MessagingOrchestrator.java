package dev.omatheusmesmo.qlawkus.messaging;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.feedback.ReplyReaction;
import dev.omatheusmesmo.qlawkus.session.SessionRequest;
import dev.omatheusmesmo.qlawkus.session.SessionResolver;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import io.quarkus.logging.Log;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;

/**
 * The way in for a message of any channel: checks who wrote it, finds its conversation, and answers it either through
 * {@link MessagingCommands} or, one at a time per conversation, with a turn of the agent. The turn keeps its place in
 * the queue until the reply is delivered.
 */
@ApplicationScoped
public class MessagingOrchestrator {

    static final String QUEUED_NOTICE = "Queued: I am still answering your earlier message, and I will reply to this one next.";

    private final MessagingAuthService authService;
    private final OwnerChatDirectory ownerChats;
    private final SessionResolver sessions;
    private final ConversationTurnGate gate;
    private final MessagingCommands commands;
    private final MessagingAgentTurn agentTurn;
    private final MessagingReplies replies;

    @Inject
    public MessagingOrchestrator(MessagingAuthService authService, OwnerChatDirectory ownerChats, SessionResolver sessions,
            ConversationTurnGate gate, MessagingCommands commands, MessagingAgentTurn agentTurn, MessagingReplies replies) {
        this.authService = authService;
        this.ownerChats = ownerChats;
        this.sessions = sessions;
        this.gate = gate;
        this.commands = commands;
        this.agentTurn = agentTurn;
        this.replies = replies;
    }

    public Uni<Void> process(MessagingMessage message) {
        return answer(message).replaceWithVoid();
    }

    /**
     * Runs the owner's message like {@link #process} and says how it ended, so an adapter can leave a final mark on
     * the message. A rejected or partial reply counts as a failed turn.
     */
    public Uni<TurnOutcome> answer(MessagingMessage message) {
        String channel = message.providerId();
        if (!authService.isAuthorized(message)) {
            MessagingLog.warn(channel, null, "Message rejected provider=%s userId=%s reason=allowlist",
                    channel, message.userId());
            return Uni.createFrom().item(TurnOutcome.IGNORED);
        }

        return Uni.createFrom().deferred(() -> processAuthorized(message))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    /**
     * Cycles the tool-progress mode of the message's chat. Checks the sender itself, because the
     * Discord slash command reaches it without going through {@link #process}. The caller must
     * run on a worker because recording the authorized chat may write to disk or PostgreSQL.
     */
    public String cycleToolProgress(MessagingMessage message) {
        if (!authService.mayCommand(message)) {
            MessagingLog.warn(message.providerId(), null, "Command rejected provider=%s userId=%s reason=allowlist",
                    message.providerId(), message.userId());
            return "Not authorized.";
        }
        ownerChats.remember(message.providerId(), message.chatId());
        return commands.cycleToolProgress(message);
    }

    /**
     * Marks the reply a reaction is on. Only someone who may command the agent rates it: whoever the wildcard lets in may
     * talk and nothing else.
     */
    public Uni<Void> react(ReplyReaction reaction) {
        if (!authService.mayCommand(MessagingMessage.text(reaction.providerId(), reaction.chatId(), reaction.userId(), ""))) {
            return Uni.createFrom().voidItem();
        }
        return Uni.createFrom().voidItem().emitOn(Infrastructure.getDefaultWorkerPool())
                .invoke(() -> replies.mark(reaction));
    }

    private Uni<TurnOutcome> processAuthorized(MessagingMessage message) {
        String channel = message.providerId();
        if (!authService.isGuest(message)) {
            ownerChats.remember(channel, message.chatId());
        }
        String conversation = memoryId(message);
        MessagingLog.info(channel, conversation, "Message accepted provider=%s chatId=%s userId=%s kind=%s length=%d",
                channel, message.chatId(), message.userId(), kindOf(message), lengthOf(message));

        return commands.tryHandle(message, conversation).orElseGet(() -> gate
                .acquire(conversation, () -> replies.announce(Optional.of(QUEUED_NOTICE), message, conversation))
                .emitOn(Infrastructure.getDefaultWorkerPool())
                .flatMap(permit -> answerWithAgent(message, conversation, permit)));
    }

    private Uni<TurnOutcome> answerWithAgent(MessagingMessage message, String conversation,
            ConversationTurnGate.Permit permit) {
        long startMs = System.currentTimeMillis();
        return Uni.createFrom()
                .item(() -> agentTurn.run(message, conversation))
                .invoke(result -> Log.debugf(
                        "MessagingOrchestrator: agent done userId=%s elapsedMs=%d responseLen=%d voice=%s",
                        message.userId(), System.currentTimeMillis() - startMs,
                        result.text() != null ? result.text().length() : 0, result.voiceRequested()))
                .onFailure().invoke(err -> Log.errorf(err,
                        "MessagingOrchestrator: processing failed userId=%s elapsedMs=%d",
                        message.userId(), System.currentTimeMillis() - startMs))
                .map(result -> new AgentReply(result, TurnOutcome.ANSWERED))
                .onFailure().recoverWithItem(err -> new AgentReply(AgentResult.textOnly(
                        "⚠️ Failed to process your message: " + summarizeError(err)), TurnOutcome.FAILED))
                .flatMap(turn -> replies.deliver(message, turn.result(), conversation)
                        .map(sent -> sent == TurnOutcome.ANSWERED ? turn.outcome() : sent))
                .onTermination().invoke(permit::release);
    }

    private static String kindOf(MessagingMessage message) {
        if (!message.attachments().isEmpty())
            return "attachments";
        return message.audio().isPresent() ? "voice" : "text";
    }

    private static long lengthOf(MessagingMessage message) {
        return message.audio().map(audio -> (long) audio.length)
                .orElseGet(() -> message.text() != null ? message.text().length() : 0L);
    }

    private String summarizeError(Throwable err) {
        Throwable root = err;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String type = root.getClass().getSimpleName();
        String msg = root.getMessage();
        if (msg == null) {
            return type;
        }
        String trimmed = msg.length() > 200 ? msg.substring(0, 200) + "..." : msg;
        return type + ": " + trimmed;
    }

    private String memoryId(MessagingMessage message) {
        return sessions.resolve(SessionRequest.chat(message.providerId(), message.chatId(), message.threadId())).id();
    }

    private record AgentReply(AgentResult result, TurnOutcome outcome) {
    }
}
