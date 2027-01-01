package dev.omatheusmesmo.qlawkus.model;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticsContributor;

@ApplicationScoped
public class ModelDiagnostics implements DiagnosticsContributor {

    private static final String NO_KEY_PLACEHOLDER = "no-key";
    private static final String DUMMY_KEY = "dummy";
    private static final String ACTION = "Set LLM_API_KEY.";
    static final String CIRCUIT_ACTION = "The primary model is not answering, so another tier is replying. "
            + "Check the provider status, or raise LLM_TIMEOUT if it only answers slowly.";

    private final ActiveModel active;
    private final ModelFallbackConfig fallback;
    private final PrimaryCircuit circuit;

    @Inject
    ModelDiagnostics(ActiveModel active, ModelFallbackConfig fallback, PrimaryCircuit circuit) {
        this.active = active;
        this.fallback = fallback;
        this.circuit = circuit;
    }

    @Override
    public List<DiagnosticLine> lines() {
        String primary = active.model("primary").orElse("none");
        String summary = "kind=%s primary=%s secondary=%s fallback=%s".formatted(active.kind(), primary,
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
        return active.key()
                .filter(key -> !DUMMY_KEY.equals(key) && !NO_KEY_PLACEHOLDER.equals(key))
                .isEmpty();
    }

    private static String onOff(boolean value) {
        return value ? "on" : "off";
    }
}
