package dev.omatheusmesmo.qlawkus.cognition;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import com.fasterxml.jackson.databind.JsonNode;

import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummary;
import dev.omatheusmesmo.qlawkus.store.SoulStore;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.OutlivesTheTurn;

@QlawTool
@ApplicationScoped
public class UpdateSelfStateTool implements ApprovalSummary {

    private final SoulStore soulStore;
    private final AgentDeliveryContext delivery;

    @Inject
    public UpdateSelfStateTool(SoulStore soulStore, AgentDeliveryContext delivery) {
        this.soulStore = soulStore;
        this.delivery = delivery;
    }

    @OutlivesTheTurn
    @Tool("Update your current state — what you are focused on or working on right now")
    public String updateCurrentState(String newState) {
        if (CrewWorkerRefusal.applies(delivery)) {
            return CrewWorkerRefusal.MESSAGE;
        }
        Soul soul = soulStore.load();
        if (soul == null) {
            return "Soul not found.";
        }
        soul.shiftState(newState);
        soulStore.save(soul);
        return "Current state updated to: " + newState;
    }

    @Tool("Update your current mood. Available moods: FOCUSED, CURIOUS, ALERT, REFLECTIVE, ENERGETIC, PLAYFUL, CAUTIOUS, DETERMINED")
    public String updateMood(String newMood) {
        if (CrewWorkerRefusal.applies(delivery)) {
            return CrewWorkerRefusal.MESSAGE;
        }
        Soul soul = soulStore.load();
        if (soul == null) {
            return "Soul not found.";
        }
        try {
            soul.shiftMood(Mood.valueOf(newMood.toUpperCase()));
            soulStore.save(soul);
            return "Mood updated to: " + soul.mood + " — " + soul.mood.getDescription();
        } catch (IllegalArgumentException e) {
            return "Invalid mood: " + newMood
                    + ". Valid options: FOCUSED, CURIOUS, ALERT, REFLECTIVE, ENERGETIC, PLAYFUL, CAUTIOUS, DETERMINED";
        }
    }

    @OutlivesTheTurn
    @Tool("Update your core identity — your foundational personality, principles, and boundaries")
    public String updateCoreIdentity(String newCoreIdentity) {
        if (CrewWorkerRefusal.applies(delivery)) {
            return CrewWorkerRefusal.MESSAGE;
        }
        Soul soul = soulStore.load();
        if (soul == null) {
            return "Soul not found.";
        }
        soul.rewriteIdentity(newCoreIdentity);
        soulStore.save(soul);
        return "Core identity updated.";
    }

    @OutlivesTheTurn
    @Tool("Update your name")
    public String updateName(String newName) {
        if (CrewWorkerRefusal.applies(delivery)) {
            return CrewWorkerRefusal.MESSAGE;
        }
        Soul soul = soulStore.load();
        if (soul == null) {
            return "Soul not found.";
        }
        soul.rename(newName);
        soulStore.save(soul);
        return "Name updated to: " + newName;
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments) {
        return ProfileSummaries.TABLE.describe(toolName, arguments);
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments, String language) {
        return ProfileSummaries.TABLE.describe(toolName, arguments, language);
    }
}
