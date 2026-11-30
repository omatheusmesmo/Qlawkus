package dev.omatheusmesmo.qlawkus.messaging;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticsContributor;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.eclipse.microprofile.config.Config;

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
        List<String> withoutToken = adapters.stream().filter(adapter -> !hasToken(adapter)).toList();
        String names = adapters.isEmpty() ? "none" : String.join(",", adapters);
        if (withoutToken.isEmpty()) {
            return List.of(new DiagnosticLine("messaging", "adapters=%s enabled=%d".formatted(names, adapters.size()),
                    DiagnosticLine.Severity.OK, null));
        }
        String summary = "adapters=%s enabled=%d no-token=%s".formatted(names, adapters.size(),
                String.join(",", withoutToken));
        String action = withoutToken.stream().map(adapter -> "Set the %s token.".formatted(adapter))
                .collect(Collectors.joining(" "));
        return List.of(new DiagnosticLine("messaging", summary, DiagnosticLine.Severity.DEGRADED, action));
    }

    private boolean hasToken(String adapter) {
        String key = "whatsapp".equals(adapter) ? "access-token" : "bot-token";
        return config.getOptionalValue("qlawkus.messaging.%s.%s".formatted(adapter, key), String.class)
                .filter(token -> !token.isBlank())
                .isPresent();
    }
}
