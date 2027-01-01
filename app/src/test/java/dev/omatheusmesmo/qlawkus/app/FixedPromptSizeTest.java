package dev.omatheusmesmo.qlawkus.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolSpecifications;
import dev.langchain4j.internal.JsonSchemaElementUtils;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.testing.scenario.RequestLog;
import dev.omatheusmesmo.qlawkus.testing.scenario.ScriptedModel;
import dev.omatheusmesmo.qlawkus.tool.FollowUpTools;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkus.arc.ClientProxy;
import io.quarkus.arc.Subclass;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The owner pays for the system prompt and for every tool definition on each round of each turn. Holds both under a
 * stated size, in characters, as the reference distribution sends them on a new instance: no skill, no owner profile
 * and no connected account. Raising a limit here is a decision, not a side effect.
 */
@QuarkusTest
@QuarkusTestResource(value = ScriptedModel.class, restrictToAnnotatedClass = true)
@TestProfile(FixedPromptSizeTest.Published.class)
class FixedPromptSizeTest {

    private static final int MAX_SYSTEM_PROMPT = 5_500;
    private static final int MAX_ALL_TOOLS = 33_000;
    private static final int MAX_TOOL = 1_200;
    private static final List<String> TOOLKITS = List.of("crew-templates", "heartbeat", "mcp", "skill-hub", "worktrees");

    /** The definitions that were longer than the limit when it was set. They may only shrink. */
    private static final Map<String, Integer> LONGER_TOOLS = Map.of(
            "startCrew", 2_900,
            "proposeCrewTemplate", 2_500,
            "scheduleTask", 2_300,
            "configureMcpConnection", 2_200,
            "queryMetrics", 1_600,
            "updateEvent", 1_600,
            "createEvent", 1_400,
            "queryLogs", 1_350);

    private static final String SHORTEN = "Shorten the description of the tool or of its parameters: say only what the name does not";

    @Inject
    AgentService agent;

    @Inject
    @QlawTool
    Instance<Object> tools;

    RequestLog requests;

    @Test
    void whatEveryRequestCarriesStaysUnderItsStatedSize() {
        agent.chatSync("fixed-prompt", "what is on my list");

        JsonNode turn = requests.bodies().stream().map(JsonMapper.shared()::readTree)
                .filter(request -> !request.path("tools").isEmpty()).findFirst().orElseThrow();
        int system = turn.path("messages").path(0).path("content").asString().length();
        int offered = StreamSupport.stream(turn.path("tools").spliterator(), false)
                .mapToInt(tool -> tool.toString().length()).sum();

        assertTrue(system <= MAX_SYSTEM_PROMPT, "the system prompt has " + system + " characters");
        assertTrue(offered <= MAX_ALL_TOOLS,
                turn.path("tools").size() + " tool definitions have " + offered + " characters");
        assertEquals(List.of(), StreamSupport.stream(turn.path("tools").spliterator(), false)
                .filter(tool -> tool.toString().length() > limit(tool.at("/function/name").asString()))
                .map(tool -> tool.at("/function/name").asString() + " (" + tool.toString().length() + ")").toList(), SHORTEN);
    }

    @Test
    void theToolkitsAreNamedAndTheirToolsLeftOut() {
        agent.chatSync("toolkits-prompt", "what is on my list");

        Map<String, String> offered = requests.bodies().stream().map(JsonMapper.shared()::readTree)
                .filter(request -> !request.path("tools").isEmpty()).findFirst().orElseThrow()
                .path("tools").valueStream().collect(Collectors.toMap(tool -> tool.at("/function/name").asString(),
                        tool -> tool.at("/function/description").asString()));
        String opener = offered.getOrDefault("openToolkit", "");

        assertEquals(TOOLKITS, TOOLKITS.stream().filter(kit -> opener.contains(kit + " (")).toList(), opener);
        assertEquals(List.of(), Stream.of("installSkill", "configureMcpConnection", "listCrewTemplates", "heartbeatStatus")
                .filter(offered::containsKey).toList());
    }

    /** A new instance has no job, terminal, crew, template, skill, MCP connection or scheduled task to act on. */
    @Test
    void aNewInstanceIsNotOfferedAToolWithNothingToActOn() {
        agent.chatSync("nothing-yet", "what is on my list");

        Set<String> offered = requests.bodies().stream().map(JsonMapper.shared()::readTree)
                .filter(request -> !request.path("tools").isEmpty()).findFirst().orElseThrow()
                .path("tools").valueStream().map(tool -> tool.at("/function/name").asString())
                .collect(Collectors.toSet());
        Set<String> waiting = tools.stream().map(ClientProxy::unwrap)
                .filter(FollowUpTools.class::isInstance)
                .flatMap(bean -> ((FollowUpTools) bean).followUps().stream()).collect(Collectors.toSet());

        assertTrue(waiting.containsAll(Set.of("jobStatus", "sendInput", "crewStatus", "runCrewTemplate",
                "runSkillScript", "publishSkill", "listMcpTools", "authorizeMcpConnection", "cancelScheduledTask")),
                waiting.toString());
        assertEquals(Set.of(), waiting.stream().filter(offered::contains).collect(Collectors.toSet()));
        assertTrue(offered.containsAll(Set.of("startJob", "startSession", "startCrew", "scheduleTask",
                "listScheduledTasks", "proposePermissionChange")), offered.toString());
    }

    /** Every extension tool, including those left out until an account or a backend is there. */
    @Test
    void noToolDefinitionIsLongerThanItsLimit() {
        List<String> tooLong = new ArrayList<>();
        for (Object proxy : tools) {
            Object bean = ClientProxy.unwrap(proxy);
            Class<?> type = bean instanceof Subclass ? bean.getClass().getSuperclass() : bean.getClass();
            for (ToolSpecification tool : ToolSpecifications.toolSpecificationsFrom(type)) {
                int length = json(tool).length();
                if (length > limit(tool.name())) {
                    tooLong.add(tool.name() + " (" + length + ")");
                }
            }
        }

        assertEquals(List.of(), tooLong, SHORTEN);
    }

    private static int limit(String tool) {
        return LONGER_TOOLS.getOrDefault(tool, MAX_TOOL);
    }

    private static String json(ToolSpecification tool) {
        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", tool.name());
        function.put("description", tool.description());
        if (tool.parameters() != null) {
            function.put("parameters", JsonSchemaElementUtils.toMap(tool.parameters()));
        }
        return JsonMapper.shared().writeValueAsString(Map.of("type", "function", "function", function));
    }

    /** The profile the image runs, on files. */
    public static class Published implements QuarkusTestProfile {
        @Override
        public String getConfigProfile() {
            return "prod";
        }
    }
}
