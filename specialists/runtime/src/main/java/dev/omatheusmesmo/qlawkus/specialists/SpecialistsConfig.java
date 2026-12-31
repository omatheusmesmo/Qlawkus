package dev.omatheusmesmo.qlawkus.specialists;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.specialists")
public interface SpecialistsConfig {

    /**
     * Model tiers permitted for specialist runs and registration. {@code default} is the agent's normal chain
     * (the primary model, then the secondary, then the local Ollama fallback). The other tiers pin one model.
     */
    @WithDefault("default,fallback")
    List<Tier> allowedModels();

    /** The roles that extensions of this distribution ship. */
    ShippedSettings shipped();

    /**
     * Deadline in seconds shared by all workers of a run. The run blocks the reply, so work that needs longer
     * belongs in a crew.
     */
    @WithDefault("90")
    @Min(1)
    @Max(300)
    int timeoutSeconds();

    /**
     * Requested output token ceiling for each specialist call. A reasoning model spends the same ceiling on its
     * reasoning, so a low one can end the call before the answer starts. An answer cut by it is dropped.
     */
    @WithDefault("5120")
    @Min(16)
    @Max(16384)
    int maxOutputTokens();

    /** Largest text snapshot one run accepts, in bytes. */
    @WithDefault("16384")
    @Min(1024)
    @Max(65536)
    int maxSnapshotBytes();

    /**
     * Largest answer accepted from one specialist, in bytes. Every answer enters the context of the turn that
     * asked, twice for a run of two, so this stays well below the snapshot.
     */
    @WithDefault("6144")
    @Min(512)
    @Max(16384)
    int maxAnswerBytes();

    /** Most tokens one specialist call may report, input included, before its answer is dropped. */
    @WithDefault("16000")
    @Min(1024)
    @Max(64000)
    int maxReportedTokens();

    /** Crews: workers that carry out the owner's tasks in the background. */
    CrewSettings crew();

    interface ShippedSettings {

        /**
         * Whether the shipped roles are offered. Turning them off keeps your changes to them as specialists of
         * your own.
         */
        @WithDefault("true")
        boolean enabled();
    }

    interface CrewSettings {

        /** Whether the crew tools are offered to the model. */
        @WithDefault("true")
        boolean enabled();

        /** Most tasks one crew accepts. */
        @WithDefault("4")
        @Min(1)
        @Max(8)
        int maxWorkers();

        /** Most crews running at the same time. A crew started past this waits in the queue. */
        @WithDefault("1")
        @Min(1)
        @Max(3)
        int maxActive();

        /** Most crews waiting for a running one to finish. A start beyond this and {@code max-active} is refused. */
        @WithDefault("3")
        @Min(0)
        int maxQueued();

        /** Most workers running at the same time, counted across every running crew. */
        @WithDefault("2")
        @Min(1)
        @Max(4)
        int concurrency();

        /**
         * Whether a restart resumes the crews it finds unfinished: workers that never started run, and workers
         * that were running are marked {@code INTERRUPTED} and never run again. When {@code false}, a restart
         * cancels everything that was unfinished.
         */
        @WithDefault("true")
        boolean resumeOnStart();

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
         * Tool calls one worker may make. The call after the last one allowed is refused and the worker ends as
         * failed.
         */
        @WithDefault("30")
        @Min(1)
        int maxToolCalls();

        /**
         * Largest result returned to a crew worker by web fetch and web search, in characters (clamped to at
         * least 512 and never above the tool's own cap). Keeps tool-loop history compact inside the worker's
         * context window.
         */
        @WithDefault("6000")
        int maxToolResultChars();

        /**
         * What the chat that started a crew gets when its last worker settles. {@code reply} runs one model
         * call that writes a short summary answering the owner's request from the results, with a line for any
         * worker that failed, timed out or was cancelled, and an offer of the details; the call is offered no
         * tool, and nothing it says is learned. The full results stay available through the crew status. A crew
         * started without a chat keeps the summary on its board entry and sends nothing. {@code notice} sends a
         * note with the state of each worker and no model turn. A call that fails or times out falls back to the
         * notice.
         */
        @WithDefault("reply")
        OnFinish onFinish();

        /**
         * Longest the reply of {@code on-finish=reply} may take, counted from the moment the reply
         * starts. When it runs out the chat gets the notice instead, and an answer that arrives later is
         * dropped.
         */
        @WithDefault("60s")
        Duration replyTimeout();

        /**
         * Longest dependency chain a crew accepts, counted in tasks (a task with no {@code after} has depth 1,
         * and one waiting on it has depth 2). Capped at 4 even when configured higher.
         */
        @WithDefault("3")
        @Min(1)
        @Max(4)
        int maxDepth();

        /**
         * Overall deadline of one crew across its dependency chains. The crew's deadline is the longest chain's
         * {@code worker-timeout} sum, bounded by this duration.
         */
        @WithDefault("30m")
        Duration maxDuration();

        /**
         * Assumed model context window (in tokens) used to budget crew worker context compaction via
         * {@code quarkus.langchain4j.compaction.profiles."crew".budget.context-window}.
         */
        @WithDefault("32000")
        @Min(2048)
        int contextTokens();

        /** Longest a worker waits for the owner to answer one {@code askOwner} question. */
        @WithDefault("15m")
        Duration askTimeout();

        /** Most {@code askOwner} questions one worker may ask in a single run. */
        @WithDefault("3")
        @Min(1)
        int maxQuestions();
    }

    enum OnFinish {
        REPLY,
        NOTICE
    }

    enum Tier {
        DEFAULT,
        FALLBACK,
        PRIMARY,
        SECONDARY;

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
