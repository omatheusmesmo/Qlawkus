package dev.omatheusmesmo.qlawkus.triggers;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.autonomy.AutonomyGate;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomySource;
import dev.omatheusmesmo.qlawkus.guard.UntrustedFrame;
import dev.omatheusmesmo.qlawkus.task.OwnerChat;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.triggers.TriggersConfig.NamedTrigger;
import io.quarkus.logging.Log;

/**
 * Accepts one inbound request and starts its turn: the credential first, then the pause, the size, the rate
 * and the single run in flight, and only then the turn. A name that is not configured is refused exactly like
 * a wrong credential.
 */
@ApplicationScoped
public class TriggerIngress {

    private static final int DEFAULT_MAX_BODY = 16384;
    private static final int SMALLEST_FRAME = 600;
    /** An event repeats the whole pull request and repository, and only a few of its fields reach the model. */
    static final int GITHUB_MAX_BODY = 1_048_576;
    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final TriggersConfig config;
    private final AutonomyGate autonomy;
    private final OwnerChatDirectory owners;
    private final TriggerTurn turn;
    private final GithubDeliveryLog deliveries;
    private final Clock clock;
    private final Executor executor;
    private final Map<String, Deque<Instant>> windows = new ConcurrentHashMap<>();
    private final Map<String, AtomicBoolean> inFlight = new ConcurrentHashMap<>();

    @Inject
    public TriggerIngress(TriggersConfig config, AutonomyGate autonomy, OwnerChatDirectory owners, TriggerTurn turn,
            GithubDeliveryLog deliveries) {
        this(config, autonomy, owners, turn, deliveries, Clock.systemUTC(),
                command -> Thread.ofVirtual().name("qlawkus-trigger-", 0).start(command));
    }

    TriggerIngress(TriggersConfig config, AutonomyGate autonomy, OwnerChatDirectory owners, TriggerTurn turn, Clock clock,
            Executor executor) {
        this(config, autonomy, owners, turn, null, clock, executor);
    }

    TriggerIngress(TriggersConfig config, AutonomyGate autonomy, OwnerChatDirectory owners, TriggerTurn turn,
            GithubDeliveryLog deliveries, Clock clock, Executor executor) {
        this.config = config;
        this.autonomy = autonomy;
        this.owners = owners;
        this.turn = turn;
        this.deliveries = deliveries;
        this.clock = clock;
        this.executor = executor;
    }

    /**
     * How many bytes to read of any request: one more than the largest limit, so a larger body is refused. It does not
     * depend on the name, because a caller could otherwise find out which names exist.
     */
    public int bytesToRead() {
        return 1 + config.named().values().stream().mapToInt(TriggerIngress::longestBody).reduce(DEFAULT_MAX_BODY, Math::max);
    }

    private static int longestBody(NamedTrigger trigger) {
        return trigger.kind() == TriggerKind.GITHUB ? GITHUB_MAX_BODY : trigger.maxBodyBytes();
    }

    public TriggerResult accept(String name, String authorization, String signature, byte[] body) {
        return accept(name, authorization, signature, null, null, body);
    }

    public TriggerResult accept(String name, String authorization, String signature, String githubEvent,
            String githubDelivery, byte[] body) {
        byte[] payload = body == null ? new byte[0] : body;
        Optional<NamedTrigger> found = Optional.ofNullable(config.named().get(name));
        if (!authorized(found, authorization, signature, payload)) {
            return TriggerResult.refused(TriggerDecision.UNAUTHORIZED);
        }
        NamedTrigger trigger = found.orElseThrow();
        if (autonomy.holds(AutonomySource.TRIGGER)) {
            return TriggerResult.refused(TriggerDecision.PAUSED);
        }
        if (payload.length > longestBody(trigger)) {
            return TriggerResult.refused(TriggerDecision.TOO_LARGE);
        }
        String deliveryId = null;
        String content;
        if (trigger.kind() == TriggerKind.GITHUB) {
            Optional<GithubEvent> event = GithubEvent.parse(githubEvent, payload,
                    trigger.github().repositories().orElse(List.of()));
            if (event.isEmpty()) {
                Log.debugf("GitHub trigger %s ignored event=%s", name, githubEvent);
                return TriggerResult.refused(TriggerDecision.IGNORED);
            }
            deliveryId = validDeliveryId(githubDelivery);
            if (deliveryId == null) {
                Log.warnf("GitHub trigger %s ignored event without a valid X-GitHub-Delivery header", name);
                return TriggerResult.refused(TriggerDecision.IGNORED);
            }
            if (deliveries.seen(name, deliveryId)) {
                Log.debugf("GitHub trigger %s ignored duplicate delivery=%s", name, deliveryId);
                return TriggerResult.refused(TriggerDecision.IGNORED);
            }
            content = event.get().render();
        } else {
            content = new String(payload, StandardCharsets.UTF_8);
        }
        if (!admit(name, trigger.perMinute())) {
            return TriggerResult.refused(TriggerDecision.RATE_LIMITED);
        }
        AtomicBoolean busy = inFlight.computeIfAbsent(name, key -> new AtomicBoolean());
        if (!busy.compareAndSet(false, true)) {
            return TriggerResult.refused(TriggerDecision.RATE_LIMITED);
        }
        Optional<OwnerChat> destination = destination(trigger);
        if (destination.isEmpty()) {
            busy.set(false);
            return TriggerResult.refused(TriggerDecision.NO_DESTINATION);
        }
        if (deliveryId != null && !claimDelivery(name, deliveryId, busy)) {
            return TriggerResult.refused(TriggerDecision.IGNORED);
        }
        String runId = UUID.randomUUID().toString();
        String framed = UntrustedFrame.render("trigger", name, null, content,
                Math.max(SMALLEST_FRAME, trigger.maxBodyBytes()));
        TriggerTurn.Request request = new TriggerTurn.Request(name, trigger.prompt().strip() + "\n\n" + framed,
                destination.get(), runId);
        try {
            executor.execute(() -> {
                try {
                    turn.run(request);
                } finally {
                    busy.set(false);
                }
            });
        } catch (RuntimeException rejected) {
            busy.set(false);
            throw rejected;
        }
        Log.infof("Trigger %s accepted run=%s destination=%s bytes=%d", name, runId, destination.get().providerId(),
                payload.length);
        return new TriggerResult(TriggerDecision.ACCEPTED, runId);
    }

    private boolean claimDelivery(String name, String deliveryId, AtomicBoolean busy) {
        try {
            boolean claimed = deliveries.claim(name, deliveryId);
            if (!claimed) {
                busy.set(false);
            }
            return claimed;
        } catch (RuntimeException failure) {
            busy.set(false);
            throw failure;
        }
    }

    private static String validDeliveryId(String header) {
        if (header == null) {
            return null;
        }
        String trimmed = header.strip();
        if (trimmed.isEmpty() || trimmed.length() > GithubDeliveryLog.MAX_DELIVERY_ID_LENGTH) {
            return null;
        }
        return trimmed;
    }

    /**
     * The credential check, before anything else is read from the request. A name that is not configured has no
     * secret, so it is compared against the fixed one and refused like a wrong credential. A GitHub trigger
     * always checks {@code X-Hub-Signature-256}.
     */
    private boolean authorized(Optional<NamedTrigger> found, String authorization, String signature, byte[] payload) {
        TriggerAuthMode mode = found
                .map(trigger -> trigger.kind() == TriggerKind.GITHUB ? TriggerAuthMode.HMAC : trigger.auth())
                .orElse(TriggerAuthMode.BEARER);
        String secret = found.flatMap(NamedTrigger::secret).orElse(null);
        return TriggerAuth.decide(mode, secret, authorization, signature, payload) == TriggerDecision.ACCEPTED;
    }

    private boolean admit(String name, int perMinute) {
        Instant now = clock.instant();
        Deque<Instant> window = windows.computeIfAbsent(name, key -> new ArrayDeque<>());
        synchronized (window) {
            Instant cutoff = now.minus(WINDOW);
            while (!window.isEmpty() && !window.getFirst().isAfter(cutoff)) {
                window.removeFirst();
            }
            if (window.size() >= perMinute) {
                return false;
            }
            window.addLast(now);
            return true;
        }
    }

    private Optional<OwnerChat> destination(NamedTrigger trigger) {
        return trigger.provider().filter(provider -> !provider.isBlank()).map(owners::lastChat)
                .orElseGet(owners::mostRecent);
    }
}
