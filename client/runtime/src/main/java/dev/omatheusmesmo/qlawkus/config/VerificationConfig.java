package dev.omatheusmesmo.qlawkus.config;

import java.time.Duration;
import java.util.Map;
import java.util.Set;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.verification")
public interface VerificationConfig {

    /**
     * The verification command of each workspace project, keyed by its directory relative to the workspace root
     * ({@code .} for the workspace itself). Only the owner sets the command: the model names a project and never a
     * command.
     */
    Map<String, Project> projects();

    interface Project {

        /**
         * The command that checks the project, run with {@code sh -c} in the project directory.
         */
        String command();

        /**
         * The longest the command may run before it is stopped and counted as failed.
         */
        @WithDefault("10m")
        Duration timeout();
    }

    /**
     * Directory names left out when looking for changed files, at any depth: build output, dependencies and caches.
     */
    @WithDefault(".git,target,build,node_modules,dist,.gradle,.idea,__pycache__,.venv,.pytest_cache,.mypy_cache")
    Set<String> ignoredDirectories();

    /**
     * Maximum characters of command output returned to the model. The end of the output is kept.
     */
    @WithDefault("4000")
    int maxSummaryChars();
}
