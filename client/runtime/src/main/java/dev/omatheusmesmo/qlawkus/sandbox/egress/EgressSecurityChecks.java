package dev.omatheusmesmo.qlawkus.sandbox.egress;

import static dev.omatheusmesmo.qlawkus.ops.security.SecurityCheck.when;

import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.ops.security.SecurityCheck;
import dev.omatheusmesmo.qlawkus.ops.security.SecurityCheck.Level;
import dev.omatheusmesmo.qlawkus.ops.security.SecurityChecks;
import dev.omatheusmesmo.qlawkus.sandbox.egress.EgressStartup.Reach;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;

/** Says when commands can send data to any host. Commands that run as the agent are a finding of their own. */
@ApplicationScoped
class EgressSecurityChecks implements SecurityChecks {

    private final EgressStartup egress;

    private final RunAsLauncher runAs;

    @Inject
    EgressSecurityChecks(EgressStartup egress, RunAsLauncher runAs) {
        this.egress = egress;
        this.runAs = runAs;
    }

    @Override
    public List<SecurityCheck> checks() {
        return List.of(new SecurityCheck("commands-reach-every-host", Level.MEDIUM,
                "A command the model was talked into can send your files to any host.",
                "Set qlawkus.sandbox.egress.mode=auto. " + EgressStartup.HOW_TO_LOCK,
                List.of("qlawkus.sandbox.egress.mode"), this::reach));
    }

    private Optional<String> reach() {
        return !runAs.enabled() ? Optional.empty()
                : egress.reach().flatMap(reach -> when(reach != Reach.LIST_ONLY,
                        reach == Reach.ANYWHERE ? "reach=every-host" : "reach=every-host-around-the-proxy"));
    }
}
