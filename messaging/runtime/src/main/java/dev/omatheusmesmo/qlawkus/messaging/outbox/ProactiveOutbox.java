package dev.omatheusmesmo.qlawkus.messaging.outbox;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.HeldMessages;
import dev.omatheusmesmo.qlawkus.agent.HeldMessagesStatus;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.messaging.MessagingConfig;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService.DeliveryReport;
import dev.omatheusmesmo.qlawkus.messaging.NotificationService.DeliveryStatus;
import dev.omatheusmesmo.qlawkus.messaging.outbox.ChatQueue.Crowd;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.task.TaskAuditEvent.Stage;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;

/**
 * Decides when a message nobody is waiting for may go. During the quiet hours, and when a chat already got its share, the
 * message is saved and goes later, in the order it came. Replies, approvals and alarms never wait here.
 *
 * <p>
 * The limit counts in memory, so a restart starts a new period. What waits is in files and survives it.
 */
@ApplicationScoped
public class ProactiveOutbox implements HeldMessages {

    static final Duration NOTICE_DELAY = Duration.ofSeconds(60);
    static final Duration RETRY_DELAY = Duration.ofMinutes(5);
    static final Duration GIVE_UP_AFTER = Duration.ofDays(3);

    /** The timer stops with the computer while it sleeps, so a long wait looks at the clock in between. */
    static final Duration LONGEST_WAIT = Duration.ofMinutes(5);

    private static final Runnable NOTHING = () -> {
    };
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DAY_AND_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** When messages wait. {@code limit} 0 means that no number of them is too many. */
    record Rules(Optional<QuietHours> quiet, int limit, Duration period, int heldMax, ZoneId zone) {

        static Rules of(MessagingConfig config, ZoneId zone) {
            return new Rules(QuietHours.of(config.quietHours().start(), config.quietHours().end(), zone),
                    config.proactive().limit(), config.proactive().period(), Math.max(1, config.proactive().heldMax()), zone);
        }
    }

    private record Chat(String providerId, String chatId) {

        static Chat of(ProactiveMessage message) {
            return new Chat(message.providerId(), message.chatId());
        }
    }

    private record Claim(ChatQueue queue, HeldMessage held, Instant at) {
    }

    private final ProactiveDelivery delivery;
    private final HeldMessageFiles files;
    private final Rules rules;
    private final Clock clock;
    private final ScheduledExecutorService timer;
    private final AgentMeters meters;
    private final Map<Chat, ChatQueue> chats = new LinkedHashMap<>();
    private int sequence;
    private ScheduledFuture<?> alarm;

    @Inject
    public ProactiveOutbox(ProactiveDelivery delivery, MessagingConfig config, AgentConfig agent, AgentMeters meters) {
        this(delivery, new HeldMessageFiles(Path.of(agent.state().root(), "held-messages")),
                Rules.of(config, ZoneId.of(agent.timezone())), Clock.systemUTC(),
                Executors.newSingleThreadScheduledExecutor(
                        Thread.ofPlatform().daemon().name("qlawkus-held-messages").factory()),
                meters);
    }

    ProactiveOutbox(ProactiveDelivery delivery, HeldMessageFiles files, Rules rules, Clock clock,
            ScheduledExecutorService timer, AgentMeters meters) {
        this.delivery = delivery;
        this.files = files;
        this.rules = rules;
        this.clock = clock;
        this.timer = timer;
        this.meters = meters;
        files.load().forEach(held -> queue(held.message()).add(held));
    }

    void onStart(@Observes StartupEvent event) {
        int held = status().held();
        if (held > 0) {
            Log.infof("%d messages were held before the restart and still wait", held);
        }
        arm();
    }

    @PreDestroy
    void stop() {
        timer.shutdownNow();
    }

    /**
     * Sends the message now, or keeps it for later. {@code onAccepted} runs when it was sent or saved, and not when it
     * failed.
     */
    public void submit(ProactiveMessage message, Runnable onAccepted) {
        if (holds(message, onAccepted)) {
            return;
        }
        DeliveryReport report = delivery.deliver(message);
        settle(message, report);
        if (report.status() == DeliveryStatus.SENT) {
            onAccepted.run();
        }
    }

    public void submit(ProactiveMessage message) {
        submit(message, NOTHING);
    }

    /**
     * Keeps the message when it has to wait and says whether it did. When it did not, the caller sends it, and its place
     * in the limit is taken. {@code onSaved} runs once the message is in a file.
     */
    public boolean holds(ProactiveMessage message, Runnable onSaved) {
        boolean saved;
        synchronized (this) {
            Instant now = clock.instant();
            ChatQueue queue = queue(message);
            Optional<HoldReason> reason = reasonToWait(message, queue, now);
            if (reason.isEmpty()) {
                queue.take(message.origin(), now);
                return false;
            }
            saved = hold(message, queue, reason.get(), now);
        }
        arm();
        delivery.record(message, Stage.DELIVERY_HELD, null);
        if (saved) {
            onSaved.run();
        }
        return true;
    }

    private Optional<HoldReason> reasonToWait(ProactiveMessage message, ChatQueue queue, Instant now) {
        if (message.origin().waits() && rules.quiet().filter(hours -> hours.covers(now)).isPresent()) {
            return Optional.of(HoldReason.QUIET_HOURS);
        }
        return message.origin().counted() && queue.crowded(now) ? Optional.of(HoldReason.LIMIT) : Optional.empty();
    }

    private boolean hold(ProactiveMessage message, ChatQueue queue, HoldReason reason, Instant now) {
        if (queue.waiting().size() >= rules.heldMax()) {
            queue.dropOldestOfTheLoudest().ifPresent(dropped -> {
                files.delete(dropped);
                count(dropped.message(), "dropped");
                delivery.record(dropped.message(), Stage.DELIVERY_FAILED, "TooManyHeld");
                Log.warnf("A held %s message was dropped, because %d wait for its chat", dropped.message().origin().label(),
                        rules.heldMax());
            });
            queue.noticeBy(now.plus(NOTICE_DELAY));
        }
        if (reason == HoldReason.LIMIT) {
            queue.noticeBy(now.plus(NOTICE_DELAY));
        }
        HeldMessage held = new HeldMessage("%015d-%06d".formatted(now.toEpochMilli(), sequence++ % 1_000_000), now, reason,
                message);
        queue.add(held);
        count(message, "held");
        Log.infof("A %s message waits, reason=%s waiting=%d", message.origin().label(), reason.label(),
                queue.waiting().size());
        return files.save(held);
    }

    private void count(ProactiveMessage message, String outcome) {
        meters.messageHeld(message.origin().label(), outcome);
    }

    private ChatQueue queue(ProactiveMessage message) {
        return chats.computeIfAbsent(Chat.of(message), chat -> new ChatQueue(rules.limit(), rules.period()));
    }

    /** Sends everything that may go now, then the notices that are due. Only the timer runs it. */
    void release() {
        try {
            for (Optional<Claim> claim = claim(); claim.isPresent(); claim = claim()) {
                send(claim.get());
            }
            crowds().forEach((chat, crowd) -> delivery.deliver(ProactiveMessage.card(crowd.origins().keySet().iterator()
                    .next(), chat.providerId(), chat.chatId(), notice(crowd))));
        } catch (RuntimeException failure) {
            Log.errorf(failure, "Held messages could not be sent and are tried again");
        } finally {
            arm();
        }
    }

    private synchronized Optional<Claim> claim() {
        Instant now = clock.instant();
        return chats.values().stream()
                .flatMap(queue -> queue.claim(now, rules.quiet()).map(held -> new Claim(queue, held, now)).stream())
                .findFirst();
    }

    private void send(Claim claim) {
        HeldMessage held = claim.held();
        DeliveryReport report = delivery.deliver(held.message().madeAt(madeAt(held.heldAt())));
        boolean again = worthAnotherTry(held, report);
        synchronized (this) {
            claim.queue().finish(held, claim.at(),
                    again ? Optional.of(clock.instant().plus(RETRY_DELAY)) : Optional.empty());
            if (!again) {
                files.delete(held);
            }
        }
        if (!again) {
            count(held.message(), "released");
            settle(held.message(), report);
        }
    }

    /** A chat that refused the message refuses it again. Anything else, such as no network, may pass. */
    private boolean worthAnotherTry(HeldMessage held, DeliveryReport report) {
        boolean unsent = report.status() == DeliveryStatus.NO_PROVIDER || report.status() == DeliveryStatus.FAILED;
        Integer http = report.httpStatus();
        boolean refused = http != null && http >= 400 && http < 500 && http != 408 && http != 429;
        return unsent && !refused && held.heldAt().plus(GIVE_UP_AFTER).isAfter(clock.instant());
    }

    /** Writes the end of a delivery down, and tells the owner when the result of a task did not fully arrive. */
    private void settle(ProactiveMessage message, DeliveryReport report) {
        delivery.record(message, report);
        boolean incomplete = report.status() == DeliveryStatus.FAILED || report.status() == DeliveryStatus.PARTIAL;
        if (incomplete && message.runId() != null && !message.failureNotice()) {
            submit(ProactiveDelivery.failureNotice(message.taskId(), message.runId(),
                    new TaskDestination(message.providerId(), message.chatId()),
                    "ran but its full reply could not be delivered"));
        }
    }

    private synchronized Map<Chat, Crowd> crowds() {
        Instant now = clock.instant();
        Map<Chat, Crowd> due = new LinkedHashMap<>();
        chats.forEach((chat, queue) -> queue.notice(now, rules.quiet()).ifPresent(crowd -> due.put(chat, crowd)));
        chats.values().removeIf(queue -> queue.idle(now));
        return due;
    }

    private MessageCard notice(Crowd crowd) {
        String origins = crowd.origins().entrySet().stream()
                .sorted(Map.Entry.comparingByValue(Comparator.reverseOrder()))
                .map(entry -> entry.getKey().label() + " " + entry.getValue()).collect(Collectors.joining(", "));
        var card = MessageCard.builder(CardKind.NOTICE, CardState.NEEDS_YOU, "Too many messages for this chat")
                .line(new OwnedText(crowd.waiting() + " messages wait and " + crowd.dropped() + " were dropped. They go out "
                        + "as places get free. The limit is " + rules.limit() + " messages in " + minutes(rules.period())
                        + "."))
                .field("From", new OwnedText(origins));
        crowd.task().ifPresent(task -> card.field("Task", new UntrustedText(task)));
        return card.footer("Pause the work or discard what waits on the Overview page of the console").build();
    }

    private static String minutes(Duration period) {
        long minutes = period.toMinutes();
        return minutes == 0 ? period.toSeconds() + " seconds" : minutes + " minutes";
    }

    private String madeAt(Instant heldAt) {
        ZonedDateTime made = heldAt.atZone(rules.zone());
        boolean today = made.toLocalDate().equals(clock.instant().atZone(rules.zone()).toLocalDate());
        return (today ? TIME : DAY_AND_TIME).format(made);
    }

    private synchronized void arm() {
        if (alarm != null) {
            alarm.cancel(false);
        }
        Instant now = clock.instant();
        chats.values().stream().flatMap(queue -> queue.nextDue(now, rules.quiet()).stream())
                .min(Comparator.naturalOrder()).ifPresent(next -> {
                    Duration wait = Duration.between(now, next).plusMillis(1);
                    long millis = Math.min(Math.max(wait.toMillis(), 1), LONGEST_WAIT.toMillis());
                    try {
                        alarm = timer.schedule(this::release, millis, TimeUnit.MILLISECONDS);
                    } catch (RejectedExecutionException stopping) {
                        Log.debug("The agent is stopping, so held messages wait for the next start");
                    }
                });
    }

    @Override
    public synchronized HeldMessagesStatus status() {
        Instant now = clock.instant();
        List<HeldMessage> waiting = chats.values().stream().flatMap(queue -> queue.waiting().stream()).toList();
        return new HeldMessagesStatus(waiting.size(), counted(waiting, held -> held.message().origin().label()),
                counted(waiting, held -> held.reason().label()),
                chats.values().stream().flatMap(queue -> queue.nextRelease(now, rules.quiet()).stream())
                        .min(Comparator.naturalOrder()).orElse(null));
    }

    private static Map<String, Long> counted(List<HeldMessage> waiting, Function<HeldMessage, String> name) {
        return waiting.stream().collect(Collectors.groupingBy(name, TreeMap::new, Collectors.counting()));
    }

    @Override
    public int discard() {
        List<HeldMessage> discarded = new ArrayList<>();
        synchronized (this) {
            for (ChatQueue queue : chats.values()) {
                for (HeldMessage held : List.copyOf(queue.waiting())) {
                    queue.remove(held);
                    files.delete(held);
                    discarded.add(held);
                }
            }
        }
        arm();
        discarded.forEach(held -> {
            count(held.message(), "discarded");
            delivery.record(held.message(), Stage.DELIVERY_FAILED, "Discarded");
        });
        Log.infof("The owner discarded %d held messages", discarded.size());
        return discarded.size();
    }
}
