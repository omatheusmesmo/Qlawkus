package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.eclipse.microprofile.config.Config;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;

class ModelDiagnosticsTest {

    private static final String SECRET = "s3cr3t-value";
    private static final String PRIMARY_KEY = "quarkus.langchain4j.openai.\"primary\".api-key";
    private static final String PRIMARY_MODEL = "quarkus.langchain4j.openai.\"primary\".chat-model.model-name";

    @Test
    void theKeyedNvidiaKindReportsItsModelAndTiersAndIsOk() {
        DiagnosticLine line = line(Optional.of("nvidia"), Optional.of(SECRET), true, true);

        assertEquals("model", line.subsystem());
        assertEquals("kind=nvidia primary=nvidia/nemotron-3-ultra secondary=on fallback=on", line.summary());
        assertEquals(DiagnosticLine.Severity.OK, line.severity());
        assertNull(line.action());
    }

    @Test
    void aKindWithoutASecondaryOrFallbackSaysOff() {
        DiagnosticLine line = line(Optional.empty(), Optional.of(SECRET), false, false);

        assertEquals("kind=openai primary=nvidia/nemotron-3-ultra secondary=off fallback=off", line.summary());
        assertEquals(DiagnosticLine.Severity.OK, line.severity());
    }

    @Test
    void aMissingKeyIsDegradedWithTheAction() {
        DiagnosticLine line = line(Optional.of("nvidia"), Optional.empty(), true, true);

        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertEquals("Set LLM_API_KEY.", line.action());
    }

    @Test
    void theDummyKeySentinelIsDegradedLikeAMissingKey() {
        DiagnosticLine line = line(Optional.of("nvidia"), Optional.of("dummy"), true, true);

        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertEquals("Set LLM_API_KEY.", line.action());
    }

    @Test
    void aBlankKeyIsDegradedLikeAMissingKey() {
        DiagnosticLine line = line(Optional.of("nvidia"), Optional.of("   "), true, true);

        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertEquals("Set LLM_API_KEY.", line.action());
    }

    @Test
    void thePlantedKeyNeverAppearsInAnyLine() {
        DiagnosticLine line = line(Optional.of("nvidia"), Optional.of(SECRET), true, true);

        assertFalse(line.summary().contains(SECRET), line.summary());
        assertFalse(String.valueOf(line.action()).contains(SECRET), line.action());
    }

    @Test
    void anOpenPrimaryCircuitIsDegradedWithTheTimeoutAction() {
        DiagnosticLine line = line(Optional.of("nvidia"), Optional.of(SECRET), true, true, true);

        assertEquals(DiagnosticLine.Severity.DEGRADED, line.severity());
        assertEquals(ModelDiagnostics.CIRCUIT_ACTION, line.action());
    }

    @Test
    void aMissingKeyKeepsItsOwnActionEvenWhileTheCircuitIsOpen() {
        DiagnosticLine line = line(Optional.of("nvidia"), Optional.empty(), true, true, true);

        assertEquals("Set LLM_API_KEY.", line.action());
    }

    @Test
    void anthropicKindReportsItsAnthropicKeyAndModel() {
        Config config = mock(Config.class);
        when(config.getOptionalValue(eq("qlawkus.openai.kind"), eq(String.class)))
                .thenReturn(Optional.of("anthropic"));
        when(config.getOptionalValue(eq("LLM_KIND"), eq(String.class))).thenReturn(Optional.empty());
        when(config.getOptionalValue(eq("quarkus.langchain4j.anthropic.\"anthropic-primary\".api-key"),
                eq(String.class))).thenReturn(Optional.of(SECRET));
        when(config.getOptionalValue(eq("quarkus.langchain4j.anthropic.\"anthropic-primary\".chat-model.model-name"),
                eq(String.class))).thenReturn(Optional.of("claude-sonnet-5-6"));
        when(config.getOptionalValue(eq(PRIMARY_KEY), eq(String.class))).thenReturn(Optional.empty());

        ModelFallbackConfig fallbackConfig = mock(ModelFallbackConfig.class);
        when(fallbackConfig.secondaryEnabled()).thenReturn(true);
        when(fallbackConfig.fallbackEnabled()).thenReturn(true);

        PrimaryCircuit circuit = mock(PrimaryCircuit.class);
        when(circuit.isOpen()).thenReturn(false);

        DiagnosticLine line = new ModelDiagnostics(ActiveModel.of(config), fallbackConfig, circuit).lines().get(0);

        assertEquals("kind=anthropic primary=claude-sonnet-5-6 secondary=on fallback=on", line.summary());
        assertEquals(DiagnosticLine.Severity.OK, line.severity());
    }

    private static DiagnosticLine line(Optional<String> kind, Optional<String> apiKey, boolean secondary,
            boolean fallback) {
        return line(kind, apiKey, secondary, fallback, false);
    }

    private static DiagnosticLine line(Optional<String> kind, Optional<String> apiKey, boolean secondary,
            boolean fallback, boolean circuitOpen) {
        Config config = mock(Config.class);
        when(config.getOptionalValue(eq("qlawkus.openai.kind"), eq(String.class))).thenReturn(kind);
        when(config.getOptionalValue(eq("LLM_KIND"), eq(String.class))).thenReturn(Optional.empty());
        when(config.getOptionalValue(eq(PRIMARY_KEY), eq(String.class))).thenReturn(apiKey);
        when(config.getOptionalValue(eq(PRIMARY_MODEL), eq(String.class)))
                .thenReturn(Optional.of("nvidia/nemotron-3-ultra"));

        ModelFallbackConfig fallbackConfig = mock(ModelFallbackConfig.class);
        when(fallbackConfig.secondaryEnabled()).thenReturn(secondary);
        when(fallbackConfig.fallbackEnabled()).thenReturn(fallback);

        PrimaryCircuit circuit = mock(PrimaryCircuit.class);
        when(circuit.isOpen()).thenReturn(circuitOpen);

        return new ModelDiagnostics(ActiveModel.of(config), fallbackConfig, circuit).lines().get(0);
    }
}
