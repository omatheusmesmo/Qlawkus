package dev.omatheusmesmo.qlawkus.cognition;

import java.time.Clock;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillContentGuard;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillSimilarity;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import io.quarkus.logging.Log;

/**
 * Lets the agent author its own procedural memory: turn a proven approach into a reusable skill,
 * or remove one that no longer applies. Skills are saved to the owned, writable root. Mirrors
 * {@link UpdateUserProfileTool} (which maintains declarative owner facts); this maintains
 * actionable how-to knowledge.
 */
@ApplicationScoped
public class ManageSkillTool {

    private final SkillStore skillStore;

    private final AgentDeliveryContext delivery;
    private final OutsideContent outside;
    private final SkillContentGuard guard;
    private final SkillSimilarity similarity;
    private final SecondCalls<Repetition> asked;

    @Inject
    public ManageSkillTool(SkillStore skillStore, AgentDeliveryContext delivery, OutsideContent outside,
            SkillContentGuard guard, SkillSimilarity similarity) {
        this(skillStore, delivery, outside, guard, similarity, Clock.systemUTC());
    }

    ManageSkillTool(SkillStore skillStore, AgentDeliveryContext delivery, OutsideContent outside,
            SkillContentGuard guard, SkillSimilarity similarity, Clock clock) {
        this.skillStore = skillStore;
        this.delivery = delivery;
        this.outside = outside;
        this.guard = guard;
        this.similarity = similarity;
        this.asked = new SecondCalls<>(clock);
    }

    @Tool("""
            Save a reusable skill (a how-to procedure) to your procedural memory, creating it or \
            replacing one with the same name. Use this when you work out a repeatable way to accomplish \
            a recurring task, so you can follow it again later instead of re-deriving it. Write the \
            instructions as concise, ordered steps. The name must be short and kebab-case (e.g. \
            "triage-inbox"); the description is one line shown in your skills list.""")
    public String createOrUpdateSkill(
            @P("Short kebab-case skill name, e.g. \"post-weekly-update\"") String name,
            @P("One-line description shown in the skills index") String description,
            @P("The full instructions as Markdown (ordered steps)") String instructions,
            @ToolMemoryId Object memoryId) {
        if (CrewWorkerRefusal.applies(delivery)) {
            return CrewWorkerRefusal.MESSAGE;
        }
        if (name == null || name.isBlank()) {
            return "A skill needs a non-empty name.";
        }
        try {
            String summary = description == null ? "" : description.strip();
            String steps = instructions == null ? "" : instructions;
            Skill skill = new Skill(name.strip(), summary, steps);
            Optional<String> refusal = guard.refusal(skill).or(() -> repetition(skill, memoryId));
            if (refusal.isPresent()) {
                return "Not saved: " + refusal.get();
            }
            Skill saved = skillStore.save(new Skill(skill.name(), summary,
                    outside.sinceTheOwnerWrote(memoryId).isPresent() ? OutsideMarks.onSkill(steps) : steps),
                    SkillCreator.AGENT);
            return "Saved skill: " + saved.name();
        } catch (RuntimeException e) {
            Log.warnf(e, "ManageSkillTool: failed to save skill %s", name);
            return "Failed to save skill '" + name + "': " + e.getMessage();
        }
    }

    /**
     * Asks whether a new skill repeats one that exists. The model that calls is the one that decides, so the question is
     * the answer to its call, and the same call again says that they are two procedures.
     */
    private Optional<String> repetition(Skill skill, Object memoryId) {
        if (skillStore.get(skill.name()).isPresent()) {
            return Optional.empty();
        }
        Optional<SkillInfo> nearest;
        try {
            nearest = similarity.nearest(skill);
        } catch (RuntimeException e) {
            Log.warnf("Skill %s is saved without comparing it with the ones that exist: %s", skill.name(), e.getMessage());
            return Optional.empty();
        }
        return nearest
                .filter(known -> !asked.isAnswerTo(new Repetition(String.valueOf(memoryId), skill.name(), known.name())))
                .map(ManageSkillTool::question);
    }

    private static String question(SkillInfo known) {
        String same = known.pinned() || !known.creator().isTheAgent()
                ? "follow that one, which is not yours to replace"
                : "follow that one, or call again with its name to improve it";
        return """
                the skill '%s' (%s) may already cover this. If it is the same procedure, %s. If it is another \
                procedure, make this same call again and it is saved.""".formatted(known.name(), known.description(), same);
    }

    private record Repetition(String memoryId, String name, String known) {
    }

    @Tool("Delete a skill from your procedural memory by its exact name.")
    public String deleteSkill(@P("The exact name of the skill to delete") String name) {
        if (CrewWorkerRefusal.applies(delivery)) {
            return CrewWorkerRefusal.MESSAGE;
        }
        if (name == null || name.isBlank()) {
            return "Provide the exact skill name to delete.";
        }
        try {
            return skillStore.delete(name.strip())
                    ? "Deleted skill: " + name
                    : "No skill named '" + name + "' was found.";
        } catch (RuntimeException e) {
            Log.warnf(e, "ManageSkillTool: failed to delete skill %s", name);
            return "Failed to delete skill '" + name + "': " + e.getMessage();
        }
    }
}
