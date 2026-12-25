package dev.omatheusmesmo.qlawkus.config;

import java.util.List;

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
     * Passive distillation: after each completed turn, mine a reusable procedure from the
     * conversation and save it as a skill.
     */
    Extractor extractor();

    /**
     * Background curation: periodically remove redundant (duplicate) skills.
     */
    Curation curation();

    /**
     * Lifecycle: age skills out of the injected index by recency of use.
     */
    Lifecycle lifecycle();

    interface Extractor {

        /**
         * Whether to distill a reusable skill from each completed conversation turn.
         */
        @WithDefault("true")
        boolean enabled();
    }

    interface Curation {

        /**
         * Whether the scheduled curation job removes redundant skills.
         */
        @WithDefault("true")
        boolean enabled();

        /**
         * Cron expression for the scheduled skill-curation job.
         */
        @WithDefault("0 50 3 * * ?")
        String cron();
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
