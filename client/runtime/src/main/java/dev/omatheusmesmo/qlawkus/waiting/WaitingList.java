package dev.omatheusmesmo.qlawkus.waiting;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkus.arc.ClientProxy;
import io.quarkus.logging.Log;

/**
 * Collects every {@link WaitingSource}, drops dismissed keys, redacts each summary and orders the
 * rest newest first. A source that throws is named in {@code incomplete} and the others still show.
 */
@ApplicationScoped
public class WaitingList {

    static final int MAX_ITEMS = 100;
    static final int SUMMARY_MAX = 160;

    private final Iterable<WaitingSource> sources;
    private final WaitingDismissals dismissed;
    private final SecretRedactor redactor;
    private final Clock clock;

    @Inject
    public WaitingList(@Any Instance<WaitingSource> sources, WaitingDismissals dismissed, SecretRedactor redactor) {
        this(sources, dismissed, redactor, Clock.systemUTC());
    }

    WaitingList(Iterable<WaitingSource> sources, WaitingDismissals dismissed, SecretRedactor redactor, Clock clock) {
        this.sources = sources;
        this.dismissed = dismissed;
        this.redactor = redactor;
        this.clock = clock;
    }

    public WaitingSnapshot snapshot() {
        Collected collected = collect();
        List<WaitingItem> visible = collected.items().stream()
                .filter(item -> !item.dismissible() || !dismissed.contains(key(item)))
                .sorted(Comparator.comparing(WaitingItem::since, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        Instant now = clock.instant();
        List<WaitingEntry> items = visible.stream().limit(MAX_ITEMS).map(item -> entry(item, now)).toList();
        return new WaitingSnapshot(visible.size(), collected.incomplete(), items);
    }

    /**
     * Hides an item that has no natural end. It changes nothing on the crew, approval or task, and an item
     * that waits for a decision is refused.
     */
    public void dismiss(String key) {
        Collected collected = collect();
        WaitingItem match = collected.items().stream().filter(item -> key.equals(key(item))).findFirst()
                .orElseThrow(() -> new WaitingRefused(404, "No waiting item with that key."));
        if (!match.dismissible()) {
            throw new WaitingRefused(409, "This item is waiting for a decision and cannot be dismissed.");
        }
        if (collected.incomplete().isEmpty()) {
            dismissed.retain(collected.liveKeys());
        }
        dismissed.add(key);
    }

    static String key(WaitingItem item) {
        long since = item.since() == null ? 0 : item.since().getEpochSecond();
        return item.kind().label() + ":" + item.id() + ":" + since;
    }

    private Collected collect() {
        List<WaitingItem> items = new ArrayList<>();
        List<String> incomplete = new ArrayList<>();
        Set<String> live = new LinkedHashSet<>();
        for (WaitingSource source : sources) {
            try {
                List<WaitingItem> produced = List.copyOf(source.waiting());
                produced.forEach(item -> live.add(key(item)));
                items.addAll(produced);
            } catch (RuntimeException e) {
                String name = ClientProxy.unwrap(source).getClass().getSimpleName();
                Log.debugf(e, "Waiting source %s could not be read", name);
                incomplete.add(name);
            }
        }
        return new Collected(items, incomplete, live);
    }

    private WaitingEntry entry(WaitingItem item, Instant now) {
        Instant since = item.since() == null ? now : item.since();
        long age = Math.max(0, Duration.between(since, now).getSeconds());
        return new WaitingEntry(item.kind(), item.id(), key(item), since, age, clean(item.summary()), item.href(),
                item.dismissible(), item.actions());
    }

    private String clean(String summary) {
        String text = summary == null ? "" : redactor.redact(summary).replaceAll("\\s+", " ").strip();
        return text.length() <= SUMMARY_MAX ? text : text.substring(0, SUMMARY_MAX);
    }

    private record Collected(List<WaitingItem> items, List<String> incomplete, Set<String> liveKeys) {
    }
}
