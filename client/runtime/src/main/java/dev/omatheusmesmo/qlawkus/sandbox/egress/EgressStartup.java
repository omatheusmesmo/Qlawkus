package dev.omatheusmesmo.qlawkus.sandbox.egress;

import java.net.InetAddress;

import jakarta.annotation.PreDestroy;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.interceptor.Interceptor;

import dev.omatheusmesmo.qlawkus.http.PublicAddresses;
import dev.omatheusmesmo.qlawkus.tool.shell.CommandProxy;
import dev.omatheusmesmo.qlawkus.tool.shell.ConversationTokens;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;

/** Starts the {@link EgressProxy} and points every command at it, before the first command can run. */
@ApplicationScoped
public class EgressStartup {

    private final EgressConfig config;

    private final RunAsLauncher runAs;

    private final ConversationTokens conversations;

    private EgressProxy proxy;

    @Inject
    public EgressStartup(EgressConfig config, RunAsLauncher runAs, ConversationTokens conversations) {
        this.config = config;
        this.runAs = runAs;
        this.conversations = conversations;
    }

    void onStart(@Observes @Priority(Interceptor.Priority.PLATFORM_BEFORE) StartupEvent start) {
        if (config.mode() == EgressConfig.Mode.OPEN) {
            return;
        }
        if (!runAs.enabled()) {
            Log.warn("qlawkus.sandbox.egress.mode=allowlist does nothing without qlawkus.shell.run-as: "
                    + "commands reach every host");
            return;
        }
        proxy = new EgressProxy(EgressAllowlist.of(config.allow()), InetAddress::getAllByName,
                PublicAddresses::isPrivate, conversations::conversationOf);
        int port = proxy.start();
        runAs.throughProxy(new CommandProxy(port));
        Log.infof("Commands reach the network through a proxy on port %d, to the hosts of qlawkus.sandbox.egress.allow",
                port);
    }

    @PreDestroy
    void stop() {
        if (proxy != null) {
            proxy.close();
        }
    }
}
