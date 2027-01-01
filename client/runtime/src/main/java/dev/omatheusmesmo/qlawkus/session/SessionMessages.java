package dev.omatheusmesmo.qlawkus.session;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate;
import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.agent.ProgramMessage;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovedExecution;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomyGate;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomySource;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.tool.BoundaryNotes.Author;
import dev.omatheusmesmo.qlawkus.tool.BoundaryNotes.Note;
import io.quarkus.logging.Log;
import io.smallrye.mutiny.infrastructure.Infrastructure;

/**
 * Carries a message from one session of the owner to another. The message always waits in the {@link SessionMailbox}, and a
 * turn for it waits behind the {@link ConversationTurnGate}: a turn that is running there reads it after its next tool
 * call, and the waiting one then finds nothing left to do. So nobody has to know whether the other session is busy, and
 * whoever sends never waits for it.
 *
 * <p>
 * The message has none of the authority of the owner. It is marked like anything that comes from outside, and the turn it
 * starts is an unattended one.
 */
@ApplicationScoped
public class SessionMessages {

    static final int MAX_HOPS = 3;
    static final int MAX_CHARS = 4_000;
    static final String REPLY_TO_REPLY_REFUSAL = "A reply to a message that expected a reply cannot itself expect a reply.";

    private static final String MAIN = "main";

    /** Why a message was not sent, in words for the model. */
    static final class NotSent extends IllegalArgumentException {

        NotSent(String reason) {
            super(reason);
        }
    }

    private final SessionMailbox mailbox;
    private final ConversationTurnGate gate;
    private final ConversationLifecycle lifecycle;
    private final AgentRunner agent;
    private final AgentDeliveryContext delivery;
    private final OwnerChatDirectory owners;
    private final Event<WorkflowResultReadyEvent> results;
    private final AutonomyGate autonomy;
    private final PermissionService permissions;
    private final Duration replyTimeout;
    private final ScheduledExecutorService timers;
    private final Executor workers;

    @Inject
    public SessionMessages(SessionMailbox mailbox, ConversationTurnGate gate, ConversationLifecycle lifecycle,
            AgentRunner agent, AgentDeliveryContext delivery, OwnerChatDirectory owners,
            Event<WorkflowResultReadyEvent> results, AutonomyGate autonomy, PermissionService permissions,
            AgentConfig config) {
        this(mailbox, gate, lifecycle, agent, delivery, owners, results, autonomy, permissions,
                config.session().replyTimeout(), replyTimers(),
                task -> Infrastructure.getDefaultWorkerPool().execute(task));
    }

    SessionMessages(SessionMailbox mailbox, ConversationTurnGate gate, ConversationLifecycle lifecycle, AgentRunner agent,
            AgentDeliveryContext delivery, OwnerChatDirectory owners, Event<WorkflowResultReadyEvent> results,
            AutonomyGate autonomy, PermissionService permissions, Duration replyTimeout,
            ScheduledExecutorService timers, Executor workers) {
        this.mailbox = mailbox;
        this.gate = gate;
        this.lifecycle = lifecycle;
        this.agent = agent;
        this.delivery = delivery;
        this.owners = owners;
        this.results = results;
        this.autonomy = autonomy;
        this.permissions = permissions;
        this.replyTimeout = replyTimeout;
        this.timers = timers;
        this.workers = workers;
    }

    @PreDestroy
    void stopTimers() {
        timers.shutdownNow();
    }

    private static ScheduledExecutorService replyTimers() {
        return Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "session-reply-timer");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** Sends a message without expecting a reply. */
    String send(String from, String target, String message) {
        return send(from, target, message, false);
    }

    /** Sends a message and says to whom, or throws {@link NotSent}. */
    String send(String from, String target, String message, boolean expectReply) {
        if (message == null || message.isBlank()) {
            throw new NotSent("The message is empty.");
        }
        String text = message.strip();
        if (text.length() > MAX_CHARS) {
            throw new NotSent("The message has " + text.length() + " characters and the limit is " + MAX_CHARS + ".");
        }
        if (autonomy.holds(AutonomySource.SESSION_MESSAGE)) {
            throw new NotSent(autonomy.paused()
                    ? "The owner paused autonomous work, so no session may start a turn in another one. "
                            + "Only the owner can end the pause."
                    : "Background work waits for the spending limit, so no session may start a turn in another one. "
                            + "Only the owner can raise the limit.");
        }
        List<Session> open = mailbox.open();
        Session to = addressed(open, from, target);
        if (expectReply && mailbox.expectsReply(to.id(), from)) {
            throw new NotSent(REPLY_TO_REPLY_REFUSAL);
        }
        int hops = mailbox.hopsOf(from) + 1;
        if (hops > MAX_HOPS) {
            throw new NotSent("This chain of messages between sessions reached its limit of " + MAX_HOPS
                    + ". It can go on after the owner writes here.");
        }
        Optional<Session> senderSession = open.stream().filter(session -> session.id().equals(from)).findFirst();
        String sender = senderSession.map(SessionMessages::name).orElse(MAIN);
        String body = expectReply
                ? "From \"" + sender + "\" (an answer is expected, to " + sender + ", id " + from + "): " + text
                : "From \"" + sender + "\": " + text;
        if (!mailbox.leave(to.id(), OutsideMarks.onHandover(body), hops)) {
            throw new NotSent("\"" + name(to) + "\" already has " + SessionMailbox.MAX_WAITING
                    + " messages waiting to be read.");
        }
        if (ApprovedExecution.active()) {
            remember(from, to.id());
        }
        mailbox.consumeExpectation(to.id(), from);
        Optional<SessionBinding> senderPlace = delivery.hasDeliveryInfo()
                ? Optional.of(new SessionBinding(delivery.providerId(), delivery.chatId(), delivery.threadId()))
                : senderSession.flatMap(this::placeOf);
        if (expectReply) {
            scheduleReplyTimeout(from, to.id(), sender, name(to), senderPlace);
        }
        tellTheOwner(sender, to, text.length());
        gate.acquire(to.id()).subscribe().with(permit -> workers.execute(() -> {
            try {
                answer(to.id());
            } finally {
                permit.release();
            }
        }), failure -> Log.errorf(failure, "Could not start a turn for a session message"));
        return name(to);
    }

    /** The message is already on its way, so a grant that cannot be written only means that the owner is asked again. */
    private void remember(String from, String to) {
        try {
            permissions.grantSessionPair(from, to, "approval", delivery.providerId());
        } catch (RuntimeException failure) {
            Log.warn("The approved pair of sessions could not be stored, so its next message asks again", failure);
        }
    }

    private void scheduleReplyTimeout(String senderId, String receiverId, String senderName, String receiverName,
            Optional<SessionBinding> senderPlace) {
        Object[] token = new Object[1];
        ScheduledFuture<?>[] scheduled = new ScheduledFuture<?>[1];
        token[0] = mailbox.expectReply(senderId, receiverId, () -> {
            ScheduledFuture<?> future = scheduled[0];
            if (future != null) {
                future.cancel(false);
            }
        });
        long delayMillis = Math.max(1L, replyTimeout.toMillis());
        scheduled[0] = timers.schedule(() -> onReplyTimeout(senderId, receiverId, senderName, receiverName, token[0],
                senderPlace), delayMillis, TimeUnit.MILLISECONDS);
    }

    private void onReplyTimeout(String senderId, String receiverId, String senderName, String receiverName,
            Object token, Optional<SessionBinding> senderPlace) {
        if (!mailbox.expireExpectation(senderId, receiverId, token)) {
            return;
        }
        String wait = timeoutText(replyTimeout);
        mailbox.leave(senderId, "No reply came from \"" + receiverName + "\" within " + wait + ".", 0);
        String line = "No reply from \"" + receiverName + "\" to \"" + senderName + "\" after " + wait + ".";
        senderPlace.ifPresent(chat -> say(chat, line));
    }

    private static String timeoutText(Duration timeout) {
        return timeout.toSeconds() < 60 ? timeout.toSeconds() + " s" : SessionLifecycle.idleText(timeout);
    }

    private static Session addressed(List<Session> open, String from, String target) {
        String wanted = target == null ? "" : target.strip();
        List<Session> others = open.stream().filter(session -> !session.id().equals(from)).toList();
        List<Session> found = others.stream()
                .filter(session -> session.id().equals(wanted) || name(session).equalsIgnoreCase(wanted)).toList();
        if (found.size() == 1) {
            return found.getFirst();
        }
        if (others.isEmpty()) {
            throw new NotSent("There is no other open session.");
        }
        throw new NotSent((found.isEmpty() ? "No other open session has that title or id."
                : "More than one open session has that title, so give the id.") + " The others are:\n"
                + others.stream().map(session -> "- \"" + name(session) + "\", id " + session.id())
                        .collect(Collectors.joining("\n")));
    }

    /** Both ends see that a message went by. The line has no text of it. */
    private void tellTheOwner(String sender, Session to, int length) {
        Optional<SessionBinding> here = delivery.hasDeliveryInfo()
                ? Optional.of(new SessionBinding(delivery.providerId(), delivery.chatId(), delivery.threadId()))
                : Optional.empty();
        Optional<SessionBinding> there = placeOf(to);
        String line = "Message from \"" + sender + "\" to \"" + name(to) + "\" (" + length + " characters).";
        here.ifPresent(place -> say(place, line));
        there.filter(place -> !place.equals(here.orElse(null))).ifPresent(place -> say(place, line));
    }

    /** Runs a turn for the messages that still wait for a session. The caller holds the conversation. */
    @ActivateRequestContext
    void answer(String id) {
        List<Note> notes = mailbox.openTurn(id);
        if (notes.isEmpty()) {
            return;
        }
        AgentDeliveryContext.Snapshot previous = delivery.snapshot();
        try {
            Optional<Session> session = mailbox.open(id);
            if (session.isEmpty()) {
                Log.infof("Session %s was closed before it read %d messages", id, notes.size());
                return;
            }
            Optional<SessionBinding> place = placeOf(session.get());
            delivery.set(id, place.map(SessionBinding::providerId).orElse(null),
                    place.map(SessionBinding::chatId).orElse(null), place.map(SessionBinding::threadId).orElse(null), true);
            lifecycle.beforeBackgroundTurn(id);
            String reply = agent.chat(id, prompt(notes));
            if (reply != null && !reply.isBlank()) {
                place.ifPresent(chat -> say(chat, reply));
            }
        } catch (RuntimeException e) {
            Log.errorf(e, "Session %s could not answer %d messages", id, notes.size());
        } finally {
            delivery.restore(previous);
        }
    }

    static String prompt(List<Note> notes) {
        return ProgramMessage.SESSION_MESSAGE.opening() + "Answer for the owner in this session. The other one does not "
                + "see the answer.\n" + Author.SESSION.block(notes);
    }

    /** What the owner reads of such a prompt. */
    static String shown(String prompt) {
        return OutsideMarks.withoutHandover(Author.SESSION.withoutBlock(prompt));
    }

    private Optional<SessionBinding> placeOf(Session session) {
        return session.bindings().stream().findFirst().or(() -> session.kind() == SessionKind.MAIN
                ? owners.mostRecent().map(chat -> new SessionBinding(chat.providerId(), chat.chatId(), null))
                : Optional.empty());
    }

    private void say(SessionBinding place, String text) {
        results.fireAsync(new WorkflowResultReadyEvent(MessageOrigin.SESSION_MESSAGE, place.providerId(), place.chatId(),
                place.threadId(), text));
    }

    static String name(Session session) {
        return session.title() != null ? session.title() : session.kind() == SessionKind.MAIN ? MAIN : session.id();
    }
}
