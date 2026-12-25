package dev.omatheusmesmo.qlawkus.model;

import java.time.Duration;
import java.time.Instant;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.exception.HttpException;

/**
 * The recent outcome of the primary provider per surface and workload, kept for readiness.
 *
 * <p>
 * A rejected key is skipped by every fault-tolerance strategy on purpose: retrying it cannot help and
 * the secondary uses the same key. That same choice leaves the breaker CLOSED while every turn fails, so
 * the breaker cannot be the signal for it. A chat model the provider does not serve goes to the next tier,
 * and the streak remembers whether that tier answered. This counts consecutive permanent failures instead, fed by the guards
 * around each attempt
 * against the primary, and {@code ModelReadinessCheck} reads it. A success resets the count; a
 * transient failure leaves it alone, since it says nothing about whether the key or the model came
 * back.
 *
 * <p>
 * Classified by the HTTP status the provider answered, which langchain4j keeps as the {@link
 * HttpException} cause of the exception it maps, so the decision does not depend on how a given
 * client names its exceptions.
 */
@ApplicationScoped
public class PermanentFailures {

    /**
     * Consecutive permanent failures on one surface, with the status and time of the latest, and whether the
     * next tier answered in place of the primary the last time it was asked.
     */
    public record Streak(int consecutive, int status, Instant lastFailure, boolean covered) {

        static final Streak NONE = new Streak(0, 0, null, false);

        Streak(int consecutive, int status, Instant lastFailure) {
            this(consecutive, status, lastFailure, false);
        }

        /**
         * Whether this streak means the surface cannot serve now: enough consecutive failures, the
         * latest still recent enough. The window lets readiness turn UP again so traffic can probe a
         * provider that may have come back, rather than holding an instance out of rotation forever.
         */
        public boolean blocks(int threshold, Duration window, Instant now) {
            return consecutive >= threshold && lastFailure != null && lastFailure.plus(window).isAfter(now);
        }

        /**
         * A repeat of the same answer keeps {@code covered}, so the status does not flicker while the next
         * tier is still working on the reply; another answer has to prove it again.
         */
        Streak failedWith(int failedStatus, Instant at) {
            return new Streak(consecutive + 1, failedStatus, at, covered && failedStatus == status);
        }

        Streak nextTier(boolean answered) {
            return new Streak(consecutive, status, lastFailure, answered);
        }
    }

    private final ConcurrentMap<String, Streak> streaks = new ConcurrentHashMap<>();
    private final Set<Integer> statuses;

    @Inject
    public PermanentFailures(ModelFallbackConfig config) {
        this.statuses = Set.copyOf(config.permanentFailure().statuses());
    }

    /**
     * Runs one attempt against the primary and records its outcome. The exception is rethrown as it
     * was: this only watches, it decides nothing about retry or fallback.
     */
    public <T> T observe(String surface, String workload, Supplier<T> attempt) {
        T result;
        try {
            result = attempt.get();
        } catch (RuntimeException e) {
            permanentStatus(e).ifPresent(status -> streaks.compute(key(surface, workload),
                    (key, streak) -> (streak == null ? Streak.NONE : streak).failedWith(status, Instant.now())));
            throw e;
        }
        streaks.remove(key(surface, workload));
        return result;
    }

    /** Records whether the tier after the primary answered; it means nothing without a streak. */
    void nextTier(String surface, String workload, boolean answered) {
        streaks.computeIfPresent(key(surface, workload), (key, streak) -> streak.nextTier(answered));
    }

    /** The current streak for a surface and workload; {@code consecutive} is 0 when there is none. */
    public Streak streak(String surface, String workload) {
        return streaks.getOrDefault(key(surface, workload), Streak.NONE);
    }

    /** The provider's status when it is one of the configured permanent ones, anywhere in the chain. */
    OptionalInt permanentStatus(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpException http && statuses.contains(http.statusCode())) {
                return OptionalInt.of(http.statusCode());
            }
        }
        return OptionalInt.empty();
    }

    private static String key(String surface, String workload) {
        return surface + "/" + workload;
    }
}
