package dev.omatheusmesmo.qlawkus.sandbox.egress;

import java.util.List;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/**
 * Which hosts the commands of the agent can reach.
 */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.sandbox.egress")
public interface EgressConfig {

    /**
     * What a command can reach: `open` leaves the network as it is, `allowlist` points commands at a proxy
     * inside the agent that connects only to the hosts of `qlawkus.sandbox.egress.allow`. It needs
     * `qlawkus.shell.run-as`.
     */
    @WithDefault("open")
    Mode mode();

    /**
     * The hosts commands can reach in the `allowlist` mode, on ports 80 and 443. `*.example.com` stands for every
     * name below `example.com` and not for `example.com` itself. Add `:port` for another port. Setting it replaces
     * the whole list.
     */
    @WithDefault("github.com,api.github.com,codeload.github.com,*.githubusercontent.com,registry.npmjs.org,"
            + "nodejs.org,pypi.org,files.pythonhosted.org,repo.maven.apache.org,repo1.maven.org,"
            + "mise-versions.jdx.dev,mise-java.jdx.dev")
    List<String> allow();

    enum Mode {
        /** Commands reach what the container reaches. */
        OPEN,
        /** Commands go through the proxy, to the listed hosts only. */
        ALLOWLIST
    }
}
