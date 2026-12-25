package dev.omatheusmesmo.qlawkus.messaging;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.Config;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticsContributor;
import dev.omatheusmesmo.qlawkus.secrets.DiscordBotToken;

@ApplicationScoped
public class MessagingDiagnostics implements DiagnosticsContributor {

    private final ProviderRegistry registry;
    private final Config config;

    @Inject
    MessagingDiagnostics(ProviderRegistry registry, Config config) {
        this.registry = registry;
        this.config = config;
    }

    @Override
    public List<DiagnosticLine> lines() {
        List<String> adapters = registry.activeProviders().stream().map(MessagingProvider::providerId).sorted()
                .toList();
        List<String> withoutToken = new ArrayList<>();
        List<String> malformedToken = new ArrayList<>();
        for (String adapter : adapters) {
            Optional<String> token = configuredToken(adapter);
            if (token.isEmpty()) {
                withoutToken.add(adapter);
            } else if ("discord".equals(adapter) && !DiscordBotToken.isValid(token.get())) {
                malformedToken.add(adapter);
            }
        }
        String names = adapters.isEmpty() ? "none" : String.join(",", adapters);
        if (withoutToken.isEmpty() && malformedToken.isEmpty()) {
            return List.of(new DiagnosticLine("messaging", "adapters=%s enabled=%d".formatted(names, adapters.size()),
                    DiagnosticLine.Severity.OK, null));
        }
        StringBuilder summary = new StringBuilder("adapters=%s enabled=%d".formatted(names, adapters.size()));
        if (!withoutToken.isEmpty()) {
            summary.append(" no-token").append('=').append(String.join(",", withoutToken));
        }
        if (!malformedToken.isEmpty()) {
            summary.append(" malformed-token").append('=').append(String.join(",", malformedToken));
        }
        List<String> actions = new ArrayList<>();
        for (String adapter : withoutToken) {
            actions.add("Set the %s token.".formatted(adapter));
        }
        if (!malformedToken.isEmpty()) {
            actions.add("Replace the %s token with the Bot token from the Discord Developer Portal Bot section and restart."
                    .formatted(String.join(",", malformedToken)));
        }
        return List.of(new DiagnosticLine("messaging", summary.toString(),
                DiagnosticLine.Severity.DEGRADED, String.join(" ", actions)));
    }

    private Optional<String> configuredToken(String adapter) {
        String key = "whatsapp".equals(adapter) ? "access-token" : "bot-token";
        return config.getOptionalValue("qlawkus.messaging.%s.%s".formatted(adapter, key), String.class)
                .filter(token -> !token.isBlank());
    }
}
