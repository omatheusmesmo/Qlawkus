package dev.omatheusmesmo.qlawkus.messaging.auth;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.messaging.MessagingProvider;
import dev.omatheusmesmo.qlawkus.messaging.ProviderRegistry;
import dev.omatheusmesmo.qlawkus.ops.security.SecurityCheck;
import dev.omatheusmesmo.qlawkus.ops.security.SecurityChecks;

/** Whether a messaging channel that is on answers anyone. */
@ApplicationScoped
class MessagingSecurityChecks implements SecurityChecks {

    private final MessagingAuthConfig config;
    private final ProviderRegistry registry;

    @Inject
    MessagingSecurityChecks(MessagingAuthConfig config, ProviderRegistry registry) {
        this.config = config;
        this.registry = registry;
    }

    @Override
    public List<SecurityCheck> checks() {
        return List.of(new SecurityCheck("messaging-open-to-anyone", SecurityCheck.Level.HIGH,
                "Anyone who finds the bot can talk to it, and an answer can hold what it knows about you.",
                "List your own ids in qlawkus.messaging.auth.allowed-users instead of *",
                List.of("qlawkus.messaging.auth.allowed-users"), this::openChannels));
    }

    private Optional<String> openChannels() {
        String open = registry.activeProviders().stream().map(MessagingProvider::providerId)
                .filter(id -> MessagingAuthService.listedIds(config.allowedUsers(), id)
                        .contains(MessagingAuthService.WILDCARD))
                .sorted().map(id -> "allowed-users." + id + "=*").collect(Collectors.joining(" "));
        return SecurityCheck.when(!open.isEmpty(), open);
    }
}
