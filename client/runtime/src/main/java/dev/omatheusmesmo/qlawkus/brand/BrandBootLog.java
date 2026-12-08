package dev.omatheusmesmo.qlawkus.brand;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;

/**
 * Resolves the brand tokens when the agent starts, so an invalid colour stops the boot with its key named
 * instead of surfacing on the first message, and logs the tokens in effect.
 */
@ApplicationScoped
public class BrandBootLog {

    void onStart(@Observes StartupEvent event, BrandTokens tokens) {
        Log.infof("Brand: name %s, accent %s, avatar %s.", tokens.name(), tokens.accent(),
                tokens.avatar().orElse("bundled qlawkus-avatar.png"));
    }
}
