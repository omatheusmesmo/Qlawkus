package dev.omatheusmesmo.qlawkus.tools.webfetch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;

class WebFetchSummariesTest {

    @Test
    void theCardShowsTheAddressInTheOwnersLanguage() {
        ObjectNode call = JsonNodeFactory.instance.objectNode().put("url", "https://example.com/a?k=v");

        assertEquals("Open \"https://example.com/a?k=v\"", describe(call, "en").summary());
        assertEquals("Abrir \"https://example.com/a?k=v\"", describe(call, "pt").summary());
    }

    @Test
    void aLongAddressKeepsItsHostAndItsEnd() {
        ObjectNode call = JsonNodeFactory.instance.objectNode()
                .put("url", "https://example.com/" + "a".repeat(400) + "?k=example-key");

        String summary = describe(call, "en").summary();

        assertTrue(summary.contains("https://example.com/"), summary);
        assertTrue(summary.contains("?k=example-key"), summary);
        assertTrue(summary.length() <= 200, summary);
    }

    private static ApprovalEffect describe(ObjectNode call, String language) {
        return WebFetchSummaries.TABLE.describe("fetchUrl", call, language).orElseThrow();
    }
}
