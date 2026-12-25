package dev.omatheusmesmo.qlawkus.console;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import org.eclipse.microprofile.config.ConfigProvider;

import io.quarkus.arc.Arc;
import io.quarkus.security.identity.SecurityIdentity;

/**
 * What the console's navigation shows, read by the shared layout. It holds no state of its own: a feature is
 * on exactly when an extension has registered its {@link ConsoleFeature} bean.
 */
@Named("consoleNavigation")
@ApplicationScoped
public class ConsoleNavigation {

    private static final String VOICE = "voice";

    private final Instance<ConsoleFeature> features;
    private final Instance<SecurityIdentity> identity;

    @Inject
    public ConsoleNavigation(Instance<ConsoleFeature> features, Instance<SecurityIdentity> identity) {
        this.features = features;
        this.identity = identity;
    }

    public boolean isVoiceEnabled() {
        return hasFeature(VOICE);
    }

    public boolean hasFeature(String name) {
        return features.stream().anyMatch(feature -> name.equals(feature.name()));
    }

    public String currentUser() {
        if (!Arc.container().requestContext().isActive() || !identity.isResolvable()) {
            return null;
        }
        SecurityIdentity current = identity.get();
        if (current == null || current.isAnonymous() || current.getPrincipal() == null) {
            return null;
        }
        return current.getPrincipal().getName();
    }

    public boolean isFormAuthEnabled() {
        return ConfigProvider.getConfig()
                .getOptionalValue("quarkus.http.auth.form.enabled", Boolean.class)
                .orElse(false);
    }
}
