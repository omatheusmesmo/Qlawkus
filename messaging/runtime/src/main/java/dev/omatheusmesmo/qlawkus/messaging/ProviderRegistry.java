package dev.omatheusmesmo.qlawkus.messaging;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.messaging.session.NativeThreadSessionSupport;
import dev.omatheusmesmo.qlawkus.task.TaskProviderAvailability;
import io.quarkus.logging.Log;

@ApplicationScoped
public class ProviderRegistry implements TaskProviderAvailability {

    private static final long READY_POLL_MILLIS = 100;

    private final Instance<MessagingProvider> providers;
    private final MessagingConfig config;

    private final Map<String, MessagingProvider> active = new LinkedHashMap<>();

    @Inject
    public ProviderRegistry(Instance<MessagingProvider> providers, MessagingConfig config) {
        this.providers = providers;
        this.config = config;
    }

    @PostConstruct
    void init() {
        for (MessagingProvider provider : providers) {
            String id = provider.providerId();
            MessagingConfig.ProviderConfig providerConfig = config.provider().get(id);
            boolean enabled = providerConfig == null || providerConfig.enabled();
            if (enabled) {
                active.put(id, provider);
                Log.infof("ProviderRegistry: registered provider=%s class=%s", id, provider.getClass().getSimpleName());
            } else {
                Log.infof("ProviderRegistry: provider=%s disabled by config", id);
            }
        }
        Log.infof("ProviderRegistry: %d active provider(s): %s", active.size(), active.keySet());
    }

    public Optional<MessagingProvider> getProvider(String providerId) {
        return Optional.ofNullable(active.get(providerId));
    }

    /** What the active provider declares, or {@link ChannelCapabilities#NONE} for an unknown or disabled one. */
    public ChannelCapabilities capabilitiesOf(String providerId) {
        return getProvider(providerId).map(MessagingProvider::capabilities).orElse(ChannelCapabilities.NONE);
    }

    public Optional<NativeThreadSessionSupport> nativeThreadSessionsOf(String providerId) {
        return getProvider(providerId).flatMap(MessagingProvider::nativeThreadSessions);
    }

    @Override
    public boolean isAvailable(String providerId) {
        return active.containsKey(providerId);
    }

    /**
     * Blocks the calling thread until the provider reports ready, for at most {@code provider-ready-wait}.
     * Returns {@code false} for an unknown provider at once, and for one that was still not ready when the
     * wait ran out, which the caller then tries anyway.
     */
    public boolean awaitReady(String providerId) {
        MessagingProvider provider = active.get(providerId);
        if (provider == null) {
            return false;
        }
        long deadline = System.nanoTime() + config.providerReadyWait().toNanos();
        while (!provider.isReady()) {
            if (System.nanoTime() - deadline >= 0) {
                Log.warnf("ProviderRegistry: provider=%s was not ready after %s, sending anyway", providerId,
                        config.providerReadyWait());
                return false;
            }
            try {
                Thread.sleep(READY_POLL_MILLIS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    public Collection<MessagingProvider> activeProviders() {
        return Collections.unmodifiableCollection(active.values());
    }
}
