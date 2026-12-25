package dev.omatheusmesmo.qlawkus.tools.selfobserve;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Unit checks for {@link LokiResults} formatting and empty-stream diagnostics. */
class LokiResultsTest {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    @Test
    void emptyStreamsResultReturnsDiagnosticGuidance() throws Exception {
        JsonNode root = MAPPER.readTree("""
                {"data":{"resultType":"streams","result":[]}}""");

        Rendering rendering = LokiResults.render(root, 50);

        assertEquals("Loki: 0 lines, newest first.", rendering.summary());
        assertFalse(rendering.body().contains("(no lines)"), rendering.body());
        assertTrue(rendering.body().contains("idle"), rendering.body());
        assertTrue(rendering.body().contains("heartbeat"), rendering.body());
        assertTrue(rendering.body().contains("crews"), rendering.body());
        assertTrue(rendering.body().contains("scheduled tasks"), rendering.body());
        assertTrue(rendering.body().contains("{service_name=~\".+\"} |= \"Agent turn\""),
                rendering.body());
        assertTrue(rendering.body().contains("quarkus.otel.sdk.disabled=false"), rendering.body());
    }
}
