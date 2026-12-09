package dev.omatheusmesmo.qlawkus.agent;

import dev.omatheusmesmo.qlawkus.cognition.Soul;
import dev.omatheusmesmo.qlawkus.config.StartupConfig;
import dev.omatheusmesmo.qlawkus.session.SessionOrigin;
import dev.omatheusmesmo.qlawkus.session.SessionRequest;
import dev.omatheusmesmo.qlawkus.session.SessionResolver;
import dev.omatheusmesmo.qlawkus.store.SoulStore;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import java.time.Duration;

@ApplicationScoped
public class StartupThoughtObserver {

    /**
     * Agent service used to generate startup reflection thoughts.
     */
    @Inject
    AgentService agentService;

    @Inject
    SessionResolver sessions;

    /**
     * Configuration controlling whether startup thought generation is enabled.
     */
    @Inject
    StartupConfig startupConfig;

    @Inject
    SoulStore soulStore;

    void onStartup(@ObservesAsync StartupEvent event) {
        logSoulState();
        if (startupConfig.enabled()) {
            generateStartupThought();
        }
    }

    void logSoulState() {
        Soul soul = soulStore.load();
        if (soul != null) {
            Log.infof("Soul initialized: %s [%s]", soul.name, soul.mood);
            Log.debugf("Soul state: %s", soul.currentState);
        } else {
            Log.warn("No Soul found in database at startup");
        }
    }

    void generateStartupThought() {
        try {
            String thought = agentService.chat(
                    sessions.resolve(SessionRequest.of(SessionOrigin.STARTUP)).id(),
                    "You just initialized. Briefly reflect on your current state in one sentence."
            )
                    .collect()
                    .in(StringBuilder::new, StringBuilder::append)
                    .await()
                    .atMost(Duration.ofSeconds(300))
                    .toString();

            Log.info("Thought ▸ Startup reflection written");
            Log.debugf("Thought ▸ Startup reflection: %s", thought.trim());
        } catch (Exception e) {
            Log.warnf("Could not generate startup thought (%s)", e.getClass().getSimpleName());
        }
    }
}
