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
     * What a command can reach. `open` leaves the network as it is. `allowlist` points commands at a proxy inside
     * the agent that connects only to the hosts of `qlawkus.sandbox.egress.allow`. A rule in the kernel keeps
     * commands from going around it, when the container may load one (`NET_ADMIN`). `auto` is `allowlist` with that
     * rule and `open` without it. `enforced` refuses every command without it. All but `open` need
     * `qlawkus.shell.run-as`.
     */
    @WithDefault("open")
    Mode mode();

    /**
     * The hosts commands can reach when the list applies, on ports 80 and 443. `*.example.com` stands for every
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
        /** The list when the kernel keeps commands to it, everything otherwise. */
        AUTO,
        /** Commands go through the proxy, to the listed hosts only. */
        ALLOWLIST,
        /** The list, and no command at all when the kernel does not keep them to it. */
        ENFORCED
    }
}
