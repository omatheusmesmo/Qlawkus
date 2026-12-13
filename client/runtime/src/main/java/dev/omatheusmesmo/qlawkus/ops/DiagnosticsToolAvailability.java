package dev.omatheusmesmo.qlawkus.ops;

import dev.omatheusmesmo.qlawkus.config.DiagnosticsConfig;
import dev.omatheusmesmo.qlawkus.tool.ToolAvailability;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Withholds {@code checkMyHealth} from the model when {@code qlawkus.diagnostics.tool-enabled} is {@code false}.
 */
@ApplicationScoped
class DiagnosticsToolAvailability implements ToolAvailability {

    private final DiagnosticsConfig config;

    @Inject
    DiagnosticsToolAvailability(DiagnosticsConfig config) {
        this.config = config;
    }

    @Override
    public boolean isOffered(String toolName) {
        return !DiagnosticsTool.TOOL_NAME.equals(toolName) || config.toolEnabled();
    }
}
