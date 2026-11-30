package dev.omatheusmesmo.qlawkus.specialists;

import dev.omatheusmesmo.qlawkus.config.AdminAuthConfig;
import java.time.Duration;
import java.util.Optional;
import java.util.function.BooleanSupplier;

final class CrewFixtures {

    private CrewFixtures() {
    }

    static SpecialistsConfig.CrewSettings settings(boolean enabled, int maxWorkers, int concurrency, Duration timeout,
            int maxResultChars, int retention) {
        return settings(enabled, maxWorkers, concurrency, timeout, maxResultChars, retention, 0, 30);
    }

    static SpecialistsConfig.CrewSettings settings(boolean enabled, int maxWorkers, int concurrency, Duration timeout,
            int maxResultChars, int retention, long maxTokens, int maxToolCalls) {
        return new SpecialistsConfig.CrewSettings() {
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
            public int maxToolCalls() {
                return maxToolCalls;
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
