package dev.omatheusmesmo.qlawkus.ops;

import java.util.List;
import java.util.Locale;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.ConfigProvider;

import dev.omatheusmesmo.qlawkus.config.CognitionConfig;
import io.quarkus.runtime.configuration.ConfigUtils;

@ApplicationScoped
public class CoreDiagnostics implements DiagnosticsContributor {

    private final CognitionConfig cognition;

    @Inject
    CoreDiagnostics(CognitionConfig cognition) {
        this.cognition = cognition;
    }

    @Override
    public List<DiagnosticLine> lines() {
        String version = ConfigProvider.getConfig()
                .getOptionalValue("quarkus.application.version", String.class)
                .orElse("unknown");
        String profile = String.join(",", ConfigUtils.getProfiles());
        String backend = cognition.backend().name().toLowerCase(Locale.ROOT);
        return List.of(
                new DiagnosticLine("core", "version=%s profile=%s".formatted(version, profile),
                        DiagnosticLine.Severity.OK, null),
                new DiagnosticLine("storage", "backend=%s".formatted(backend), DiagnosticLine.Severity.OK, null));
    }
}
