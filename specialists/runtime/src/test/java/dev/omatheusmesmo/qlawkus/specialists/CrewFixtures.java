package dev.omatheusmesmo.qlawkus.specialists;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.config.AdminAuthConfig;

final class CrewFixtures {

    private CrewFixtures() {
    }

    static String text(MessageCardReadyEvent event) {
        MessageCard card = event.card();
        List<String> parts = new ArrayList<>();
        parts.add(card.title());
        card.lines().forEach(line -> parts.add(line.value()));
        card.fields().forEach(field -> parts.add(field.value().value()));
        card.footer().ifPresent(parts::add);
        return String.join("\n", parts);
    }

    static SpecialistsConfig.CrewSettings settings(boolean enabled, int maxWorkers, int concurrency, Duration timeout,
            int maxResultChars, int retention) {
        return settings(enabled, maxWorkers, concurrency, timeout, maxResultChars, retention, 0, 30);
    }

    static SpecialistsConfig.CrewSettings settings(boolean enabled, int maxWorkers, int concurrency, Duration timeout,
            int maxResultChars, int retention, long maxTokens, long workerMaxTokens, int maxToolCalls) {
        return settings(enabled, maxWorkers, concurrency, timeout, maxResultChars, retention, maxTokens,
                workerMaxTokens, maxToolCalls, SpecialistsConfig.OnFinish.NOTICE, Duration.ofMinutes(1), 1, 0, false,
                3, Duration.ofMinutes(30));
    }

    static SpecialistsConfig.CrewSettings settings(boolean enabled, int maxWorkers, int concurrency, Duration timeout,
            int maxResultChars, int retention, long maxTokens, int maxToolCalls) {
        return settings(enabled, maxWorkers, concurrency, timeout, maxResultChars, retention, maxTokens, 0,
                maxToolCalls, SpecialistsConfig.OnFinish.NOTICE, Duration.ofMinutes(1), 1, 0, false, 3,
                Duration.ofMinutes(30));
    }

    static SpecialistsConfig.CrewSettings settings(boolean enabled, int maxWorkers, int concurrency, Duration timeout,
            int maxResultChars, int retention, SpecialistsConfig.OnFinish onFinish) {
        return settings(enabled, maxWorkers, concurrency, timeout, maxResultChars, retention, 0, 30, onFinish,
                Duration.ofMinutes(1));
    }

    static SpecialistsConfig.CrewSettings settings(boolean enabled, int maxWorkers, int concurrency, Duration timeout,
            int maxResultChars, int retention, SpecialistsConfig.OnFinish onFinish, Duration replyTimeout) {
        return settings(enabled, maxWorkers, concurrency, timeout, maxResultChars, retention, 0, 30, onFinish,
                replyTimeout);
    }

    static SpecialistsConfig.CrewSettings settings(boolean enabled, int maxWorkers, int concurrency, Duration timeout,
            int maxResultChars, int retention, long maxTokens, int maxToolCalls, SpecialistsConfig.OnFinish onFinish,
            Duration replyTimeout) {
        return settings(enabled, maxWorkers, concurrency, timeout, maxResultChars, retention, maxTokens, maxToolCalls,
                onFinish, replyTimeout, 1, 0, false);
    }

    static SpecialistsConfig.CrewSettings queueing(int maxWorkers, int concurrency, int maxActive, int maxQueued,
            boolean resumeOnStart) {
        return settings(true, maxWorkers, concurrency, Duration.ofMinutes(1), 4000, 20, 0, 30,
                SpecialistsConfig.OnFinish.NOTICE, Duration.ofMinutes(1), maxActive, maxQueued, resumeOnStart);
    }

    static SpecialistsConfig.CrewSettings settings(boolean enabled, int maxWorkers, int concurrency, Duration timeout,
            int maxResultChars, int retention, long maxTokens, int maxToolCalls, SpecialistsConfig.OnFinish onFinish,
            Duration replyTimeout, int maxActive, int maxQueued, boolean resumeOnStart) {
        return settings(enabled, maxWorkers, concurrency, timeout, maxResultChars, retention, maxTokens, maxToolCalls,
                onFinish, replyTimeout, maxActive, maxQueued, resumeOnStart, 3, Duration.ofMinutes(30));
    }

    static SpecialistsConfig.CrewSettings settings(boolean enabled, int maxWorkers, int concurrency, Duration timeout,
            int maxResultChars, int retention, long maxTokens, int maxToolCalls, SpecialistsConfig.OnFinish onFinish,
            Duration replyTimeout, int maxActive, int maxQueued, boolean resumeOnStart, int maxDepth,
            Duration maxDuration) {
        return settings(enabled, maxWorkers, concurrency, timeout, maxResultChars, retention, maxTokens, 0,
                maxToolCalls, onFinish, replyTimeout, maxActive, maxQueued, resumeOnStart, maxDepth, maxDuration);
    }

    static SpecialistsConfig.CrewSettings settings(boolean enabled, int maxWorkers, int concurrency, Duration timeout,
            int maxResultChars, int retention, long maxTokens, long workerMaxTokens, int maxToolCalls,
            SpecialistsConfig.OnFinish onFinish, Duration replyTimeout, int maxActive, int maxQueued,
            boolean resumeOnStart, int maxDepth, Duration maxDuration) {
        return settings(enabled, maxWorkers, concurrency, timeout, maxResultChars, retention, maxTokens,
                workerMaxTokens, maxToolCalls, onFinish, replyTimeout, maxActive, maxQueued, resumeOnStart,
                maxDepth, maxDuration, Duration.ofMinutes(15), 3);
    }

    static SpecialistsConfig.CrewSettings settings(boolean enabled, int maxWorkers, int concurrency, Duration timeout,
            int maxResultChars, int retention, long maxTokens, long workerMaxTokens, int maxToolCalls,
            SpecialistsConfig.OnFinish onFinish, Duration replyTimeout, int maxActive, int maxQueued,
            boolean resumeOnStart, int maxDepth, Duration maxDuration, Duration askTimeout, int maxQuestions) {
        return new SpecialistsConfig.CrewSettings() {
            @Override
            public int maxActive() {
                return maxActive;
            }

            @Override
            public int maxQueued() {
                return maxQueued;
            }

            @Override
            public boolean resumeOnStart() {
                return resumeOnStart;
            }

            @Override
            public boolean enabled() {
                return enabled;
            }

            @Override
            public int maxWorkers() {
                return maxWorkers;
            }

            @Override
            public int concurrency() {
                return concurrency;
            }

            @Override
            public Duration workerTimeout() {
                return timeout;
            }

            @Override
            public int maxResultChars() {
                return maxResultChars;
            }

            @Override
            public int retention() {
                return retention;
            }

            @Override
            public long maxTokens() {
                return maxTokens;
            }

            @Override
            public long workerMaxTokens() {
                return workerMaxTokens;
            }

            @Override
            public int maxToolCalls() {
                return maxToolCalls;
            }

            @Override
            public int maxToolResultChars() {
                return 6000;
            }

            @Override
            public SpecialistsConfig.OnFinish onFinish() {
                return onFinish;
            }

            @Override
            public Duration replyTimeout() {
                return replyTimeout;
            }

            @Override
            public int maxDepth() {
                return maxDepth;
            }

            @Override
            public Duration maxDuration() {
                return maxDuration;
            }

            @Override
            public int contextTokens() {
                return 32_000;
            }

            @Override
            public Duration askTimeout() {
                return askTimeout;
            }

            @Override
            public int maxQuestions() {
                return maxQuestions;
            }
        };
    }

    static AdminAuthConfig admin() {
        return new AdminAuthConfig() {
            @Override
            public String username() {
                return "qlawkus";
            }

            @Override
            public String role() {
                return "admin";
            }

            @Override
            public Optional<String> passwordHash() {
                return Optional.empty();
            }

            @Override
            public Argon2 argon2() {
                return () -> false;
            }
        };
    }

    static void await(BooleanSupplier condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("condition was not met in time");
            }
            Thread.onSpinWait();
        }
    }
}
