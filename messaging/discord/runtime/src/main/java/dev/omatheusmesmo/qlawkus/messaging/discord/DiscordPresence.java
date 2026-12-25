package dev.omatheusmesmo.qlawkus.messaging.discord;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;

import dev.omatheusmesmo.qlawkus.approval.ApprovalBatchPromptEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovalOutcomeEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovalPromptEvent;
import discord4j.core.GatewayDiscordClient;
import discord4j.core.object.presence.ClientActivity;
import discord4j.core.object.presence.ClientPresence;
import io.quarkus.logging.Log;
import reactor.core.scheduler.Schedulers;

/**
 * The bot's status line, which says what the agent is doing in fixed words only: {@code Idle}, {@code Working},
 * {@code Running crew <done>/<total>}, or {@code Waiting on you} while an approval is pending. The gateway limits
 * presence updates, so a change is published at most once per {@link #MIN_INTERVAL}.
 */
@ApplicationScoped
public class DiscordPresence {

    static final Duration MIN_INTERVAL = Duration.ofSeconds(15);

    enum Status {
        IDLE("Idle"),
        WORKING("Working"),
        RUNNING_CREW("Running crew"),
        WAITING_ON_YOU("Waiting on you");

        private final String label;

        Status(String label) {
            this.label = label;
        }

        String label(int done, int total) {
            return this == RUNNING_CREW && total > 0 ? label + " " + done + "/" + total : label;
        }
    }

    private final Supplier<Instant> clock;
    private final BiConsumer<Runnable, Duration> later;
    private final Set<String> pendingApprovals = new HashSet<>();
    private final Map<String, int[]> crewProgress = new HashMap<>();
    private int activeTurns;
    private GatewayDiscordClient gateway;
    private Status desired = Status.IDLE;
    private int desiredCrewDone;
    private int desiredCrewTotal;
    private Status published;
    private int publishedCrewDone;
    private int publishedCrewTotal;
    private Instant publishedAt;
    private boolean flushScheduled;

    public DiscordPresence() {
        this(Instant::now, DiscordPresence::scheduleAfter);
    }

    DiscordPresence(Supplier<Instant> clock, BiConsumer<Runnable, Duration> later) {
        this.clock = clock;
        this.later = later;
    }

    static Status statusOf(int pendingApprovals, int activeTurns, int crewDone, int crewTotal) {
        if (pendingApprovals > 0) {
            return Status.WAITING_ON_YOU;
        }
        if (crewTotal > 0) {
            return Status.RUNNING_CREW;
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

    synchronized void crewProgress(String crewId, int done, int total) {
        crewProgress.put(crewId, new int[] { done, total });
        requestUpdate();
    }

    synchronized void crewSettled(String crewId) {
        crewProgress.remove(crewId);
        requestUpdate();
    }

    void onPrompt(@ObservesAsync ApprovalPromptEvent event) {
        approvalPending(event.requestId());
    }

    void onBatchPrompt(@ObservesAsync ApprovalBatchPromptEvent event) {
        event.requests().forEach(request -> approvalPending(request.id()));
    }

    void onOutcome(@ObservesAsync ApprovalOutcomeEvent event) {
        if (event.batch().isEmpty()) {
            approvalDecided(event.request().id());
        } else {
            event.batch().forEach(request -> approvalDecided(request.id()));
        }
    }

    private void requestUpdate() {
        int[] crew = primaryCrew();
        desiredCrewDone = crew[0];
        desiredCrewTotal = crew[1];
        desired = statusOf(pendingApprovals.size(), activeTurns, desiredCrewDone, desiredCrewTotal);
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

    private int[] primaryCrew() {
        if (crewProgress.isEmpty()) {
            return new int[] { 0, 0 };
        }
        int done = 0;
        int total = 0;
        for (int[] progress : crewProgress.values()) {
            done += progress[0];
            total += progress[1];
        }
        return new int[] { done, total };
    }

    private synchronized void flush() {
        flushScheduled = false;
        publishIfChanged();
    }

    private void publishIfChanged() {
        if (gateway == null || (desired == published && desiredCrewDone == publishedCrewDone
                && desiredCrewTotal == publishedCrewTotal)) {
            return;
        }
        published = desired;
        publishedCrewDone = desiredCrewDone;
        publishedCrewTotal = desiredCrewTotal;
        publishedAt = clock.get();
        String label = published.label(publishedCrewDone, publishedCrewTotal);
        gateway.updatePresence(ClientPresence.online(ClientActivity.custom(label)))
                .subscribe(ignored -> {
                },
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
