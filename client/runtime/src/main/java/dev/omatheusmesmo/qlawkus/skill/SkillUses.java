package dev.omatheusmesmo.qlawkus.skill;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import io.quarkus.logging.Log;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Counts the use of a skill, which is not the same as looking at it. A skill was used when one of its scripts ran, or
 * when a turn loaded its instructions and then went on to call something else: that is the only trace following a
 * procedure leaves. The count decides which skills age, so a skill somebody only inspected must not look alive.
 */
@ApplicationScoped
public class SkillUses {

    /** The tool that loads the instructions of a skill, or shows one of its scripts. */
    public static final String VIEW_TOOL = "viewSkill";

    private static final Set<String> SCRIPT_TOOLS = Set.of("runSkillScript", "runInstalledSkillScript");

    /** Calls that look at skills or edit them, which is what somebody tidying up the skills does. */
    private static final Set<String> ABOUT_SKILLS = Set.of(VIEW_TOOL, "createOrUpdateSkill", "deleteSkill");

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final SkillStore skills;

    @Inject
    public SkillUses(SkillStore skills) {
        this.skills = skills;
    }

    /** A script of this skill ran. */
    public void recordScriptRun(String skill) {
        record(skill);
    }

    /** Counts once each skill that the messages of a finished turn show was followed. */
    public void recordFollowed(List<ChatMessage> turn) {
        followed(turn).stream().filter(name -> skills.get(name).isPresent()).forEach(this::record);
    }

    /** The skills whose instructions these messages loaded, followed or not. */
    public Set<String> loaded(List<ChatMessage> turn) {
        return turn.stream().filter(AiMessage.class::isInstance).map(AiMessage.class::cast)
                .flatMap(answer -> answer.toolExecutionRequests().stream())
                .filter(call -> VIEW_TOOL.equals(call.name()) && argument(call, "script").isEmpty())
                .map(call -> argument(call, "name")).filter(name -> skills.get(name).isPresent())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * The skills whose instructions were loaded in one step and acted on in a later one. Calls of the same step were
     * chosen together, before the model had read anything. A script run counts by itself, so it says nothing more about
     * its own skill.
     */
    static Set<String> followed(List<ChatMessage> turn) {
        Set<String> loaded = new LinkedHashSet<>();
        Set<String> followed = new LinkedHashSet<>();
        for (ChatMessage message : turn) {
            if (!(message instanceof AiMessage answer) || !answer.hasToolExecutionRequests()) {
                continue;
            }
            Set<String> loadedNow = new HashSet<>();
            for (ToolExecutionRequest call : answer.toolExecutionRequests()) {
                if (VIEW_TOOL.equals(call.name())) {
                    if (argument(call, "script").isEmpty()) {
                        loadedNow.add(argument(call, "name"));
                    }
                } else if (!ABOUT_SKILLS.contains(call.name())) {
                    String ran = SCRIPT_TOOLS.contains(call.name()) ? argument(call, "skill") : "";
                    loaded.stream().filter(name -> !name.equals(ran)).forEach(followed::add);
                }
            }
            loaded.addAll(loadedNow);
        }
        return followed;
    }

    private static String argument(ToolExecutionRequest call, String name) {
        try {
            JsonNode value = JSON.readTree(call.arguments()).path(name);
            return value.isString() ? value.stringValue().strip() : "";
        } catch (JacksonException | IllegalArgumentException e) {
            return "";
        }
    }

    private void record(String name) {
        try {
            skills.recordUse(name);
        } catch (RuntimeException e) {
            Log.debugf(e, "Failed to record the use of skill %s", name);
        }
    }
}
