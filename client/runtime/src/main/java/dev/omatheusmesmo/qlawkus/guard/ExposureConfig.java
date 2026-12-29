package dev.omatheusmesmo.qlawkus.guard;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/** Runtime configuration for what the agent may do after reading text someone else wrote. */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.guard")
public interface ExposureConfig {

    enum Exposure {
        /** The call waits for the owner. */
        ASK,
        /** The call runs as the permission matrix says. */
        OFF
    }

    /**
     * What happens to a call that can take data out (sending, running a command, a remote MCP tool that changes something)
     * or that writes what a later turn follows (a scheduled task, the owner profile, a specialist, the heartbeat checklist)
     * once the turn has read text someone other than the owner wrote, such as a web page or an email. With {@code ask}
     * it waits for the owner, whatever the permission matrix allows. The owner's next message starts afresh.
     */
    @WithDefault("ask")
    Exposure exposure();
}
