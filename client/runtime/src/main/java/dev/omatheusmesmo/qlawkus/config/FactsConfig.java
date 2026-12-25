package dev.omatheusmesmo.qlawkus.config;

import java.time.Duration;
import java.util.List;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/** What counts as a fact worth keeping, for both the remember tool and the post-turn extractor. */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.facts")
public interface FactsConfig {

    String DEFAULT_SUBJECTS = "gh,git,cli,command line,command-line,tool,token,credential,credentials,api key,"
            + "login,session,service,server,build,pipeline,ci,test suite,docker,container,database,connection,"
            + "network,vpn,deployment";

    String DEFAULT_STATES = "authenticated,logged in,signed in,authorized,installed,configured,available,"
            + "reachable,unreachable,running,working,down,broken,failing,failed,passing,expired,unavailable,offline,online";

    /**
     * Words that name a tool, credential, service or build. A statement is not stored as a fact when one of
     * these is followed, within the same sentence, by one of {@code transient-states} (for example "the gh
     * command line tool is not authenticated"): it describes the environment at one moment of one task, not
     * something durable about the owner. An empty list turns the check off.
     */
    @WithDefault(DEFAULT_SUBJECTS)
    List<String> transientSubjects();

    /**
     * Words that say whether something works right now, such as {@code authenticated}, {@code running} or
     * {@code failing}. Paired with {@code transient-subjects}; an empty list turns the check off.
     */
    @WithDefault(DEFAULT_STATES)
    List<String> transientStates();

    /**
     * How long a fact the agent recorded as {@code observed} (something it saw in the environment while working,
     * such as a version or a port) stays valid. The memory review drops it afterwards instead of letting it be
     * read as true. A fact the owner stated, or the extractor inferred, does not expire.
     */
    @WithDefault("PT72H")
    Duration observedTtl();
}
