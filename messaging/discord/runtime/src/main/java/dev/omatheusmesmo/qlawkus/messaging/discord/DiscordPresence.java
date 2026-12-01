package dev.omatheusmesmo.qlawkus.messaging.discord;

import dev.omatheusmesmo.qlawkus.approval.ApprovalOutcomeEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovalPromptEvent;
import discord4j.core.GatewayDiscordClient;
import discord4j.core.object.presence.ClientActivity;
import discord4j.core.object.presence.ClientPresence;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * The bot's status line, which says what the agent is doing in two fixed words: {@code Idle}, {@code Working}
 * or {@code Waiting on you} while an approval is pending. Only these labels are ever sent, never model text. The
 * gateway limits presence updates, so a change is published at most once per {@link #MIN_INTERVAL}, and a change
 * inside that window is sent once as the latest state when the window closes.
 */
@ApplicationScoped
public class DiscordPresence {

    static final Duration MIN_INTERVAL = Duration.ofSeconds(15);

    enum Status {
        IDLE("Idle"),
        WORKING("Working"),
        WAITING_ON_YOU("Waiting on you");

        private final String label;

        Status(String label) {
            this.label = label;
        }

        String label() {
            return label;
        }
    }

    private final Supplier<Instant> clock;
    private final BiConsumer<Runnable, Duration> later;
    private final Set<String> pendingApprovals = new HashSet<>();
    private int activeTurns;
    private GatewayDiscordClient gateway;
    private Status desired = Status.IDLE;
    private Status published;
    private Instant publishedAt;
    private boolean flushScheduled;

    public DiscordPresence() {
        this(Instant::now, DiscordPresence::scheduleAfter);
    }

    DiscordPresence(Supplier<Instant> clock, BiConsumer<Runnable, Duration> later) {
        this.clock = clock;
        this.later = later;
    }

    static Status statusOf(int pendingApprovals, int activeTurns) {
        if (pendingApprovals > 0) {
            return Status.WAITING_ON_YOU;
        }
        return activeTurns > 0 ? Status.WORKING : Status.IDLE;
    }

    synchronized void attach(GatewayDiscordClient gateway) {
        this.gateway = gateway;
        published = null;
        publishedAt = null;
        requestUpdate();
    }

    synchronized void detach() {
        gateway = null;
    }

    synchronized void turnStarted() {
        activeTurns++;
        requestUpdate();
    }

    synchronized void turnFinished() {
        activeTurns = Math.max(0, activeTurns - 1);
        requestUpdate();
    }

    synchronized void approvalPending(String requestId) {
        pendingApprovals.add(requestId);
        requestUpdate();
    }

    synchronized void approvalDecided(String requestId) {
        pendingApprovals.remove(requestId);
        requestUpdate();
    }

    void onPrompt(@ObservesAsync ApprovalPromptEvent event) {
        approvalPending(event.requestId());
    }

    void onOutcome(@ObservesAsync ApprovalOutcomeEvent event) {
        approvalDecided(event.request().id());
    }

    private void requestUpdate() {
        desired = statusOf(pendingApprovals.size(), activeTurns);
        if (flushScheduled) {
            return;
        }
        Duration wait = waitBeforeNextPublish();
        if (wait.isZero()) {
            publishIfChanged();
        } else {
            flushScheduled = true;
            later.accept(this::flush, wait);
        }
    }

    private synchronized void flush() {
        flushScheduled = false;
        publishIfChanged();
    }

    private void publishIfChanged() {
        if (gateway == null || desired == published) {
            return;
        }
        published = desired;
        publishedAt = clock.get();
        gateway.updatePresence(ClientPresence.online(ClientActivity.custom(desired.label())))
                .subscribe(ignored -> {},
                        error -> Log.warnf("Discord: presence update failed error=%s", error.getClass().getSimpleName()));
    }

    private Duration waitBeforeNextPublish() {
        if (publishedAt == null) {
            return Duration.ZERO;
        }
        Duration remaining = MIN_INTERVAL.minus(Duration.between(publishedAt, clock.get()));
        return remaining.isNegative() ? Duration.ZERO : remaining;
    }

    private static void scheduleAfter(Runnable task, Duration delay) {
        Schedulers.parallel().schedule(task, delay.toMillis(), TimeUnit.MILLISECONDS);
    }
}
