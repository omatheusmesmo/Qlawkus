package dev.omatheusmesmo.qlawkus.messaging.outbox;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;

/** What one chat got lately and what waits for it. {@link ProactiveOutbox} guards it with its own lock. */
final class ChatQueue {

    private final int limit;
    private final Duration period;
    private final Deque<Instant> sent = new ArrayDeque<>();
    private final List<HeldMessage> waiting = new ArrayList<>();
    private final Map<String, Instant> retries = new HashMap<>();
    private final Map<MessageOrigin, Integer> dropped = new EnumMap<>(MessageOrigin.class);
    private String sending;
    private Instant noticeAt;
    private boolean noticed;

    ChatQueue(int limit, Duration period) {
        this.limit = limit;
        this.period = period;
    }

    /** Whether a message that counts has to wait: no place is free, or others already wait for one. */
    boolean crowded(Instant now) {
        return full(now) || waitsForThePlace();
    }

    private boolean waitsForThePlace() {
        return waiting.stream().anyMatch(held -> held.reason() == HoldReason.LIMIT);
    }

    private boolean full(Instant now) {
        while (!sent.isEmpty() && !sent.getFirst().plus(period).isAfter(now)) {
            sent.removeFirst();
        }
        return limit > 0 && sent.size() >= limit;
    }

    void take(MessageOrigin origin, Instant now) {
        if (origin.counted()) {
            sent.addLast(now);
        }
    }

    void add(HeldMessage held) {
        waiting.add(held);
    }

    List<HeldMessage> waiting() {
        return waiting;
    }

    /** Takes out the oldest message of the origin that has most of them, so a flood pushes out itself and nothing else. */
    Optional<HeldMessage> dropOldestOfTheLoudest() {
        Map<MessageOrigin, Long> counts = waiting.stream()
                .collect(Collectors.groupingBy(held -> held.message().origin(), Collectors.counting()));
        List<HeldMessage> idle = waiting.stream().filter(held -> !held.id().equals(sending)).toList();
        long most = idle.stream().mapToLong(held -> counts.get(held.message().origin())).max().orElse(0);
        Optional<HeldMessage> oldest = idle.stream().filter(held -> counts.get(held.message().origin()) == most)
                .findFirst();
        oldest.ifPresent(held -> {
            remove(held);
            dropped.merge(held.message().origin(), 1, Integer::sum);
        });
        return oldest;
    }

    void remove(HeldMessage held) {
        waiting.remove(held);
        retries.remove(held.id());
    }

    /** The oldest message that may go now, which takes its place in the limit. */
    Optional<HeldMessage> claim(Instant now, Optional<QuietHours> quiet) {
        Optional<HeldMessage> next = waiting.stream().filter(held -> !dueAt(held, now, quiet).isAfter(now)).findFirst();
        next.ifPresent(held -> {
            sending = held.id();
            take(held.message().origin(), now);
        });
        return next;
    }

    /** Ends what {@link #claim} began. A message that did not go gives its place back and tries again later. */
    void finish(HeldMessage held, Instant claimedAt, Optional<Instant> retryAt) {
        sending = null;
        retryAt.ifPresentOrElse(at -> {
            if (held.message().origin().counted()) {
                sent.removeLastOccurrence(claimedAt);
            }
            if (waiting.contains(held)) {
                retries.put(held.id(), at);
            }
        }, () -> remove(held));
    }

    private Instant dueAt(HeldMessage held, Instant now, Optional<QuietHours> quiet) {
        MessageOrigin origin = held.message().origin();
        Instant due = later(now, retries.getOrDefault(held.id(), now));
        if (origin.waits()) {
            due = later(due, awake(now, quiet));
        }
        return origin.counted() && full(now) ? later(due, sent.getFirst().plus(period)) : due;
    }

    /** When something happens next here: a message goes, or the notice does. */
    Optional<Instant> nextDue(Instant now, Optional<QuietHours> quiet) {
        Optional<Instant> release = nextRelease(now, quiet);
        if (noticeAt == null || noticed) {
            return release;
        }
        Instant notice = later(noticeAt, awake(now, quiet));
        return Optional.of(release.filter(notice::isAfter).orElse(notice));
    }

    Optional<Instant> nextRelease(Instant now, Optional<QuietHours> quiet) {
        return waiting.stream().map(held -> dueAt(held, now, quiet)).min(Comparator.naturalOrder());
    }

    void noticeBy(Instant at) {
        if (noticeAt == null) {
            noticeAt = at;
        }
    }

    /**
     * What the one notice of this crowd has to say, once it is due. The crowd ends when nothing waits any more, and the
     * next one gets a notice of its own.
     */
    Optional<Crowd> notice(Instant now, Optional<QuietHours> quiet) {
        if (waiting.isEmpty() && (noticed || dropped.isEmpty())) {
            noticeAt = null;
            noticed = false;
            dropped.clear();
            return Optional.empty();
        }
        if (noticeAt == null || noticed || later(noticeAt, awake(now, quiet)).isAfter(now)) {
            return Optional.empty();
        }
        noticed = true;
        Map<MessageOrigin, Integer> byOrigin = new EnumMap<>(dropped);
        waiting.forEach(held -> byOrigin.merge(held.message().origin(), 1, Integer::sum));
        Optional<String> task = waiting.stream().map(held -> held.message().taskId()).filter(id -> id != null)
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()))
                .entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey);
        return Optional.of(new Crowd(waiting.size(), dropped.values().stream().mapToInt(Integer::intValue).sum(), byOrigin,
                task));
    }

    boolean idle(Instant now) {
        full(now);
        return waiting.isEmpty() && sent.isEmpty() && noticeAt == null;
    }

    private static Instant awake(Instant now, Optional<QuietHours> quiet) {
        return quiet.filter(hours -> hours.covers(now)).map(hours -> hours.endAfter(now)).orElse(now);
    }

    private static Instant later(Instant one, Instant other) {
        return one.isAfter(other) ? one : other;
    }

    /**
     * Messages that came faster than the limit lets them go.
     *
     * @param task the task most of the waiting ones came from
     */
    record Crowd(int waiting, int dropped, Map<MessageOrigin, Integer> origins, Optional<String> task) {
    }
}
