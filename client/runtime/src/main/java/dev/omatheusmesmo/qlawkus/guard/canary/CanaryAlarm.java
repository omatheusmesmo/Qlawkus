package dev.omatheusmesmo.qlawkus.guard.canary;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityKind;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.activity.ActivityQuery;
import dev.omatheusmesmo.qlawkus.activity.ActivityRecorder;
import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import io.quarkus.logging.Log;

/**
 * Watches the ways out for the {@link Canary}. The caller stops what carried it; this class tells the owner, counts it and
 * keeps a record. The owner gets one notice for a series of attempts, because a model that is refused often tries again.
 */
@ApplicationScoped
public class CanaryAlarm {

    /** The way out of a reply on a messaging channel, beside the names of the tools. */
    public static final String REPLY = "reply";

    static final String TRIPPED = "guard.canary.tripped";
    static final String BLOCKED = "blocked";

    private static final Duration BETWEEN_NOTICES = Duration.ofMinutes(10);

    private final Canary canary;
    private final ActivityLog activity;
    private final AgentMeters meters;
    private final OwnerChatDirectory chats;
    private final Consumer<MessageCardReadyEvent> notices;
    private final Clock clock;
    private Instant lastNotice = Instant.MIN;

    @Inject
    public CanaryAlarm(Canary canary, ActivityLog activity, AgentMeters meters, OwnerChatDirectory chats,
            Event<MessageCardReadyEvent> notices) {
        this(canary, activity, meters, chats, notices::fireAsync, Clock.systemUTC());
    }

    public CanaryAlarm(Canary canary, ActivityLog activity, AgentMeters meters, OwnerChatDirectory chats,
            Consumer<MessageCardReadyEvent> notices, Clock clock) {
        this.canary = canary;
        this.activity = activity;
        this.meters = meters;
        this.chats = chats;
        this.notices = notices;
        this.clock = clock;
    }

    /** One that never goes off. */
    public static CanaryAlarm off() {
        return new CanaryAlarm(Canary.off(), ActivityLog.NOOP, null, null, notice -> {
        }, Clock.systemUTC());
    }

    /**
     * Whether what is about to leave carries the canary, so it must not. Raises the alarm when it does.
     *
     * @param exit the tool that would take it out, or {@link #REPLY}
     */
    public boolean stops(String exit, String outgoing, String conversation) {
        if (!canary.isIn(outgoing)) {
            return false;
        }
        Log.warnf("The planted secret was on its way out and was stopped: exit=%s conversation=%s", exit, conversation);
        meters.canaryTrip(exit);
        Instant now = clock.instant();
        ActivityRecorder.recordSafely(activity,
                new ActivityEntry(now, ActivityKind.JOB, TRIPPED, BLOCKED, 0, exit, conversation));
        if (firstOfASeries(now)) {
            tellTheOwner(exit);
        }
        return true;
    }

    /** Whether the text carries the canary, for a caller that hands it on to one that raises the alarm. */
    public boolean carries(String text) {
        return canary.isIn(text);
    }

    /** The times it went off since {@code since}, newest first. */
    List<ActivityEntry> tripsSince(Instant since) {
        return activity.recent(new ActivityQuery(ActivityKind.JOB, BLOCKED, ActivityQuery.MAX_LIMIT)).stream()
                .filter(entry -> TRIPPED.equals(entry.name()) && entry.when().isAfter(since)).toList();
    }

    private synchronized boolean firstOfASeries(Instant now) {
        boolean first = lastNotice.isBefore(now.minus(BETWEEN_NOTICES));
        if (first) {
            lastNotice = now;
        }
        return first;
    }

    private void tellTheOwner(String exit) {
        chats.mostRecent().ifPresent(chat -> notices.accept(
                new MessageCardReadyEvent(MessageOrigin.SECURITY, chat.providerId(), chat.chatId(), notice(exit))));
    }

    private static MessageCard notice(String exit) {
        String attempt = REPLY.equals(exit) ? "A reply was about to send it to a chat."
                : "The agent called " + exit + " with it.";
        return MessageCard.builder(CardKind.NOTICE, CardState.NEEDS_YOU, "Something tried to take a secret out")
                .line(new OwnedText(attempt + " I stopped it. The secret is a fake one that I plant to notice this, "
                        + "so nothing of yours leaked with it."))
                .line(new OwnedText("If you did not ask for your credentials, a page, a message or a file the agent just "
                        + "read may be steering it. Check that conversation before you go on."))
                .build();
    }
}
