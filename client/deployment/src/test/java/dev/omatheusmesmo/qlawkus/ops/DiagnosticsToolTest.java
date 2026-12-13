package dev.omatheusmesmo.qlawkus.ops;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.QlawToolProvider;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

@QuarkusTest
class DiagnosticsToolTest {

    @Inject
    @QlawTool
    DiagnosticsTool tool;

    @Inject
    QlawToolProvider toolProvider;

    @Test
    void offeredByDefaultThroughToolProvider() {
        boolean present = toolProvider.provideTools(null).tools().keySet().stream()
                .anyMatch(spec -> DiagnosticsTool.TOOL_NAME.equals(spec.name()));
        assertTrue(present, "checkMyHealth should be offered when tool-enabled=true");
        assertTrue(tool.checkMyHealth().contains("core | "), tool.checkMyHealth());
    }
}
