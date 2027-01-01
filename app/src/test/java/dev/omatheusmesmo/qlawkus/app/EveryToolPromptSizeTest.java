package dev.omatheusmesmo.qlawkus.app;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.testing.scenario.RequestLog;
import dev.omatheusmesmo.qlawkus.testing.scenario.ScriptedModel;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What the reference distribution sends in the first request without {@code qlawkus.agent.toolkits.enabled}. */
@QuarkusTest
@QuarkusTestResource(value = ScriptedModel.class, restrictToAnnotatedClass = true)
@TestProfile(EveryToolPromptSizeTest.PublishedWithoutToolkits.class)
class EveryToolPromptSizeTest {

    private static final int MAX_ALL_TOOLS = 43_500;

    @Inject
    AgentService agent;

    RequestLog requests;

    @Test
    void everyToolIsSentAndNoToolkitIsOffered() {
        agent.chatSync("every-tool", "what is on my list");

        JsonNode tools = requests.bodies().stream().map(JsonMapper.shared()::readTree)
                .filter(request -> !request.path("tools").isEmpty()).findFirst().orElseThrow().path("tools");
        Set<String> offered = tools.valueStream().map(tool -> tool.at("/function/name").asString())
                .collect(Collectors.toSet());
        int size = tools.valueStream().mapToInt(tool -> tool.toString().length()).sum();

        assertTrue(offered.containsAll(Set.of("installSkill", "configureMcpConnection", "listMcpConnections",
                "listCrewTemplates", "heartbeatStatus", "proposePermissionChange")), offered.toString());
        assertFalse(offered.contains("openToolkit"), offered.toString());
        assertTrue(size <= MAX_ALL_TOOLS, offered.size() + " tool definitions have " + size + " characters");
    }

    /** The profile the image runs, on files, with the option off. */
    public static class PublishedWithoutToolkits implements QuarkusTestProfile {
        @Override
        public String getConfigProfile() {
            return "prod";
        }

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.agent.toolkits.enabled", "false");
        }
    }
}
