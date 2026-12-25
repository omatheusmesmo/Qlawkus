package dev.omatheusmesmo.qlawkus.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentService;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What the reference distribution sends in the first request with {@code qlawkus.agent.toolkits.enabled}. */
@QuarkusTest
@QuarkusTestResource(value = ScriptedModel.class, restrictToAnnotatedClass = true)
@TestProfile(ToolkitsPromptSizeTest.PublishedWithToolkits.class)
class ToolkitsPromptSizeTest {

    private static final int MAX_ALL_TOOLS = 33_000;
    private static final List<String> TOOLKITS = List.of("crew-templates", "heartbeat", "mcp", "permissions", "skill-hub");

    @Inject
    AgentService agent;

    RequestLog requests;

    @Test
    void theToolkitsAreNamedAndTheirToolsLeftOut() {
        agent.chatSync("toolkits-prompt", "what is on my list");

        List<JsonNode> offered = requests.bodies().stream().map(JsonMapper.shared()::readTree)
                .filter(request -> !request.path("tools").isEmpty()).findFirst().orElseThrow()
                .path("tools").valueStream().toList();
        String opener = offered.stream().filter(tool -> "openToolkit".equals(tool.at("/function/name").asString()))
                .map(tool -> tool.at("/function/description").asString()).findFirst().orElseThrow();
        int size = offered.stream().mapToInt(tool -> tool.toString().length()).sum();

        assertEquals(TOOLKITS, TOOLKITS.stream().filter(kit -> opener.contains(kit + " (")).toList(), opener);
        assertTrue(size <= MAX_ALL_TOOLS, offered.size() + " tool definitions have " + size + " characters");
    }

    /** The profile the image runs, on files, with the option on. */
    public static class PublishedWithToolkits implements QuarkusTestProfile {
        @Override
        public String getConfigProfile() {
            return "prod";
        }

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.agent.toolkits.enabled", "true");
        }
    }
}
