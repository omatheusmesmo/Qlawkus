package dev.omatheusmesmo.qlawkus.config;

import java.util.List;

import jakarta.validation.constraints.Min;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/**
 * Runtime configuration for the skill subsystem (procedural memory).
 */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.skills")
public interface SkillsConfig {

    /**
     * Whether the skill subsystem is active (index injection, tools and stores).
     */
    @WithDefault("true")
    boolean enabled();

    /**
     * Directories scanned for SKILL.md skill folders, in precedence order. Every root is read;
     * the first one is the owned, writable root where the agent's self-authored skills are saved.
     * Defaults to an isolated qlawkus-owned directory so self-authored skills never pollute the
     * shared cross-agent {@code .agents/skills} on the host. Add {@code .agents/skills} here to
     * opt into cross-agent sharing (sensible inside a container).
     */
    @WithDefault("${user.home}/.qlawkus/skills")
    List<String> roots();

    /**
     * Maximum number of skills whose name and description are injected into the system prompt
     * each turn, the most recently used first. Caps prompt growth as the library grows; the full
     * body is always loadable on demand via the {@code viewSkill} tool.
     */
    @WithDefault("50")
    int maxInjected();

    /**
     * Size, in characters, that the injected list of skills may reach with descriptions. Above it the
     * least recently used skills are listed by name only, and stay loadable via the {@code viewSkill}
     * tool. Pinned skills keep their description longest.
     */
    @WithDefault("4000")
    int maxIndexChars();

    /**
     * Number of skills, whatever their state, from which passive distillation stops and the owner is told once. A
     * skill the owner adds or asks for is still saved. Skills that come with an extension do not count.
     */
    @WithDefault("100")
    int maxTotal();

    /**
     * Passive distillation: after a completed turn, look for a reusable procedure and keep it as a
     * skill, or improve the skill that covers it.
     */
    Extractor extractor();

    /**
     * Proposals: what passive distillation keeps waits here until the owner accepts it.
     */
    Proposals proposals();

    /**
     * Similarity: a new skill of the agent that may repeat one that exists is questioned before it is saved.
     */
    Similarity similarity();

    /**
     * Background curation: periodically propose one skill for several that are the same procedure.
     */
    Curation curation();

    /**
     * Lifecycle: age skills out of the injected index by recency of use.
     */
    Lifecycle lifecycle();

    interface Extractor {

        /**
         * Whether to distill reusable skills from completed conversation turns. A new one is a proposal,
         * which no prompt lists until the owner accepts it.
         */
        @WithDefault("true")
        boolean enabled();

        /**
         * How many new skills may be distilled in one day, on the clock of {@code qlawkus.agent.timezone}.
         * Once reached, no turn is looked at until the next day.
         */
        @WithDefault("3")
        @Min(0)
        int maxNewPerDay();
    }

    interface Proposals {

        /**
         * How many times a proposed skill has to be used to become active without the owner accepting it.
         */
        @WithDefault("2")
        @Min(1)
        int promoteAfterUses();

        /**
         * Days after which a proposed skill that was not used, improved or pinned is deleted, by the
         * lifecycle sweep.
         */
        @WithDefault("14")
        @Min(1)
        int expireAfterDays();
    }

    interface Similarity {

        /**
         * Whether a new skill is compared with the ones that exist, by the embedding model, before the agent
         * saves it.
         */
        @WithDefault("true")
        boolean enabled();

        /**
         * Cosine similarity from which an existing skill is close enough to ask whether the new one is the same
         * procedure. It never decides by itself, so a low value costs a question and a high one lets a duplicate
         * in. With two embedding models, six wordings of one procedure measured between 0.64 and 0.82, and
         * different procedures on one topic up to 0.74.
         */
        @WithDefault("0.65")
        double threshold();
    }

    interface Curation {

        /**
         * Whether the scheduled curation job looks for skills of the agent that are the same procedure, and proposes one
         * that replaces them. It needs {@code qlawkus.skills.similarity.enabled}.
         */
        @WithDefault("true")
        boolean enabled();

        /**
         * Cron expression for the scheduled skill-curation job.
         */
        @WithDefault("0 50 3 * * ?")
        String cron();

        /**
         * How many times one run may ask the model. What is left waits for the next run.
         */
        @WithDefault("5")
        @Min(0)
        int maxCalls();
    }

    interface Lifecycle {

        /**
         * Whether the scheduled lifecycle sweep ages skills out of the injected index.
         */
        @WithDefault("true")
        boolean enabled();

        /**
         * Days of non-use after which a skill is marked stale (still injected).
         */
        @WithDefault("30")
        int staleAfterDays();

        /**
         * Days of non-use after which a skill is archived (excluded from the index, still loadable).
         */
        @WithDefault("90")
        int archiveAfterDays();

        /**
         * Cron expression for the scheduled skill-lifecycle sweep.
         */
        @WithDefault("0 40 3 * * ?")
        String cron();
    }
}
