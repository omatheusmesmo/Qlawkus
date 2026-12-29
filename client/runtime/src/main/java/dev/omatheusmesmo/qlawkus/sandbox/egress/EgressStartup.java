package dev.omatheusmesmo.qlawkus.sandbox.egress;

import java.net.InetAddress;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import jakarta.annotation.PreDestroy;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.interceptor.Interceptor;

import dev.omatheusmesmo.qlawkus.http.PublicAddresses;
import dev.omatheusmesmo.qlawkus.sandbox.egress.EgressConfig.Mode;
import dev.omatheusmesmo.qlawkus.tool.shell.CommandProxy;
import dev.omatheusmesmo.qlawkus.tool.shell.ConversationTokens;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;

/**
 * Decides at the start what commands can reach, before the first of them runs: loads the {@link EgressLock} and points
 * commands at the {@link EgressProxy}.
 */
@ApplicationScoped
public class EgressStartup {

    static final String HOW_TO_LOCK = "Start the container with --cap-add NET_ADMIN on a network of its own";

    private static final long DECISION_SECONDS = 20;

    /** What commands can reach. */
    public enum Reach {
        /** Every host the container reaches. */
        ANYWHERE,
        /** The listed hosts, as long as a command follows the proxy settings. */
        LIST_BY_CONVENTION,
        /** The listed hosts and nothing else. */
        LIST_ONLY
    }

    private final EgressConfig config;

    private final RunAsLauncher runAs;

    private final ConversationTokens conversations;

    private final EgressLock lock;

    private final EgressHosts hosts;

    private final CompletableFuture<Reach> reach = new CompletableFuture<>();

    private volatile EgressProxy proxy;

    @Inject
    public EgressStartup(EgressConfig config, RunAsLauncher runAs, ConversationTokens conversations, EgressLock lock,
            EgressHosts hosts) {
        this.config = config;
        this.runAs = runAs;
        this.conversations = conversations;
        this.lock = lock;
        this.hosts = hosts;
    }

    void onStart(@Observes @Priority(Interceptor.Priority.PLATFORM_BEFORE) StartupEvent start) {
        if (config.mode() == Mode.OPEN) {
            reach.complete(Reach.ANYWHERE);
            return;
        }
        hosts.load();
        if (runAs.enabled()) {
            runAs.prepareInBackground(this::decide);
            return;
        }
        if (config.mode() == Mode.ENFORCED) {
            throw new IllegalStateException("qlawkus.sandbox.egress.mode=enforced needs qlawkus.shell.run-as: "
                    + "commands that run as the agent share its network");
        }
        if (config.mode() == Mode.ALLOWLIST) {
            Log.warn("qlawkus.sandbox.egress.mode=allowlist does nothing without qlawkus.shell.run-as: "
                    + "commands reach every host");
        }
        reach.complete(Reach.ANYWHERE);
    }

    private void decide() {
        boolean locked = lock.engage();
        if (!locked && config.mode() == Mode.ENFORCED) {
            reach.complete(Reach.ANYWHERE);
            throw new IllegalStateException("qlawkus.sandbox.egress.mode=enforced, and commands can go around the list "
                    + "of hosts. " + HOW_TO_LOCK);
        }
        if (!locked && config.mode() == Mode.AUTO) {
            Log.info("Commands reach every host. " + HOW_TO_LOCK
                    + " and they reach only the hosts of the list");
            reach.complete(Reach.ANYWHERE);
            return;
        }
        proxy = new EgressProxy(hosts::allows, InetAddress::getAllByName, PublicAddresses::isPrivate,
                conversations::conversationOf);
        runAs.throughProxy(new CommandProxy(proxy.start()));
        if (locked) {
            Log.info("Commands reach only the hosts of the list");
        } else {
            Log.warn("Commands are pointed at the hosts of the list and can go around it. "
                    + HOW_TO_LOCK);
        }
        reach.complete(locked ? Reach.LIST_ONLY : Reach.LIST_BY_CONVENTION);
    }

    /** What commands can reach, or empty while that is still being found out. */
    public Optional<Reach> reach() {
        return Optional.ofNullable(reach.copy().completeOnTimeout(null, DECISION_SECONDS, TimeUnit.SECONDS).join());
    }

    /** Whether commands are held to the list. False while that is still being found out, and never waits. */
    public boolean listApplies() {
        return reach.getNow(Reach.ANYWHERE) != Reach.ANYWHERE;
    }

    @PreDestroy
    void stop() {
        if (proxy != null) {
            proxy.close();
        }
    }
}
