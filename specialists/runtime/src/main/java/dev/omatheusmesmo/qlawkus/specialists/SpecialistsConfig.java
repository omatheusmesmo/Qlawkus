package dev.omatheusmesmo.qlawkus.specialists;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.specialists")
public interface SpecialistsConfig {

    /**
     * Model tiers permitted for specialist runs and registration. {@code default} is the agent's normal chain
     * (the primary model, then the secondary, then the local Ollama fallback). The other tiers pin one model.
     */
    @WithDefault("default,fallback")
    List<Tier> allowedModels();

    /** Deadline in seconds shared by all workers of a run. */
    @WithDefault("45")
    @Min(1)
    @Max(45)
    int timeoutSeconds();

    /** Requested output token ceiling for each specialist call. */
    @WithDefault("256")
    @Min(16)
    @Max(256)
    int maxOutputTokens();

    /** Crews: workers that carry out the owner's tasks in the background. */
    CrewSettings crew();

    interface CrewSettings {

        /** Whether the crew tools are offered to the model. */
        @WithDefault("true")
        boolean enabled();

        /** Most tasks one crew accepts. */
        @WithDefault("4")
        @Min(1)
        @Max(8)
        int maxWorkers();

        /** Most workers running at the same time. */
        @WithDefault("2")
        @Min(1)
        @Max(4)
        int concurrency();

        /** Deadline of one worker, counted from the moment it starts running. */
        @WithDefault("10m")
        Duration workerTimeout();

        /** Most characters kept from a worker's result. A longer result is cut and marked. */
        @WithDefault("4000")
        @Min(100)
        int maxResultChars();

        /** Finished crews kept on disk. The oldest are removed first. */
        @WithDefault("20")
        @Min(1)
        int retention();

        /**
         * Tokens a crew may use in all, summed over the model responses of its workers. Once the sum passes this,
         * queued workers are cancelled and running ones stop after the model call they are in. {@code 0} means no
         * budget.
         */
        @WithDefault("200000")
        @Min(0)
        long maxTokens();

        /**
         * Tool calls one worker may make. The call after the last one allowed is refused and the worker ends as
         * failed.
         */
        @WithDefault("30")
        @Min(1)
        int maxToolCalls();
    }

    enum Tier {
        DEFAULT, FALLBACK, PRIMARY, SECONDARY;

        static Tier parse(String value) {
            if (value != null) {
                for (Tier tier : values()) {
                    if (tier.name().equalsIgnoreCase(value.strip())) {
                        return tier;
                    }
                }
            }
            throw SpecialistProblem.invalid("Choose a supported tier.");
        }

        static void requirePermitted(List<Tier> permitted, Tier tier) {
            if (!permitted.contains(tier)) {
                throw SpecialistProblem.invalid("Model tier " + tier.word() + " is not permitted. Permitted tiers: "
                        + permitted.stream().map(Tier::word).distinct().collect(Collectors.joining(", ")) + ".");
            }
        }

        String word() {
            return name().toLowerCase(Locale.ROOT);
        }
    }
}
