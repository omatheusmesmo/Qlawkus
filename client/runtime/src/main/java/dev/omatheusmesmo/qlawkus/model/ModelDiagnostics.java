package dev.omatheusmesmo.qlawkus.model;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.Config;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticsContributor;

@ApplicationScoped
public class ModelDiagnostics implements DiagnosticsContributor {

    private static final String DEFAULT_KIND = "openai";
    private static final String KIND = "qlawkus.openai.kind";
    private static final String KIND_ALIAS = "LLM_KIND";
    private static final String PRIMARY_KEY = "quarkus.langchain4j.openai.\"primary\".api-key";
    private static final String PRIMARY_MODEL = "quarkus.langchain4j.openai.\"primary\".chat-model.model-name";
    private static final String NO_KEY_PLACEHOLDER = "no-key";
    private static final String DUMMY_KEY = "dummy";
    private static final String ACTION = "Set LLM_API_KEY.";
    static final String CIRCUIT_ACTION = "The primary model is not answering, so another tier is replying. "
            + "Check the provider status, or raise LLM_TIMEOUT if it only answers slowly.";

    private final Config config;
    private final ModelFallbackConfig fallback;
    private final PrimaryCircuit circuit;

    @Inject
    ModelDiagnostics(Config config, ModelFallbackConfig fallback, PrimaryCircuit circuit) {
        this.config = config;
        this.fallback = fallback;
        this.circuit = circuit;
    }

    @Override
    public List<DiagnosticLine> lines() {
        String kind = ProviderKind.of(read(KIND).or(() -> read(KIND_ALIAS)).orElse(DEFAULT_KIND)).name()
                .toLowerCase(Locale.ROOT);
        String primary = read(PRIMARY_MODEL).orElse("none");
        String summary = "kind=%s primary=%s secondary=%s fallback=%s".formatted(kind, primary,
                onOff(fallback.secondaryEnabled()), onOff(fallback.fallbackEnabled()));
        if (keyMissing()) {
            return List.of(new DiagnosticLine("model", summary, DiagnosticLine.Severity.DEGRADED, ACTION));
        }
        if (circuit.isOpen()) {
            return List.of(new DiagnosticLine("model", summary, DiagnosticLine.Severity.DEGRADED, CIRCUIT_ACTION));
        }
        return List.of(new DiagnosticLine("model", summary, DiagnosticLine.Severity.OK, null));
    }

    private boolean keyMissing() {
        return read(PRIMARY_KEY)
                .filter(key -> !key.isEmpty() && !DUMMY_KEY.equals(key) && !NO_KEY_PLACEHOLDER.equals(key))
                .isEmpty();
    }

    private Optional<String> read(String key) {
        return config.getOptionalValue(key, String.class).map(String::strip).filter(value -> !value.isEmpty());
    }

    private static String onOff(boolean value) {
        return value ? "on" : "off";
    }
}
