package dev.omatheusmesmo.qlawkus.ops;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.tool.QlawToolProvider;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

@QuarkusTest
@TestProfile(DiagnosticsToolDisabledTest.DisabledProfile.class)
class DiagnosticsToolDisabledTest {

    public static class DisabledProfile implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.diagnostics.tool-enabled", "false");
        }
    }

    @Inject
    QlawToolProvider toolProvider;

    @Test
    void doesNotOfferCheckMyHealthWhenDisabled() {
        boolean present = toolProvider.provideTools(null).tools().keySet().stream()
                .anyMatch(spec -> DiagnosticsTool.TOOL_NAME.equals(spec.name()));
        assertFalse(present, "checkMyHealth must be withheld when qlawkus.diagnostics.tool-enabled=false");
    }
}
