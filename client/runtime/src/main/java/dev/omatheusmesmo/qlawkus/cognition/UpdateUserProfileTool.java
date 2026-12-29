package dev.omatheusmesmo.qlawkus.cognition;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import com.fasterxml.jackson.databind.JsonNode;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummary;
import dev.omatheusmesmo.qlawkus.store.UserProfileStore;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.OutlivesTheTurn;

/**
 * Lets the agent maintain its owner's profile ({@link UserProfile}), which is injected into the
 * system prompt every turn. Mirrors {@link UpdateSelfStateTool} (which maintains the agent's own
 * {@link Soul}); this one maintains what the agent knows about the person it serves.
 */
@QlawTool
@ApplicationScoped
public class UpdateUserProfileTool implements ApprovalSummary {

    private final UserProfileStore userProfileStore;
    private final AgentDeliveryContext delivery;

    @Inject
    public UpdateUserProfileTool(UserProfileStore userProfileStore, AgentDeliveryContext delivery) {
        this.userProfileStore = userProfileStore;
        this.delivery = delivery;
    }

    @OutlivesTheTurn
    @Tool("""
            Record or update what you know about your owner (the single person you serve). Use this for \
            durable, profile-level facts: their name, role, location, stack, preferences, ongoing \
            projects. This profile is injected into every conversation, so keep it compact and current. \
            It replaces the existing profile, so include everything that should still be remembered.""")
    public String updateUserProfile(
            @P("The owner's profile as a compact set of durable facts in markdown") String profile) {
        if (CrewWorkerRefusal.applies(delivery)) {
            return CrewWorkerRefusal.MESSAGE;
        }
        UserProfile userProfile = userProfileStore.load();
        if (userProfile == null) {
            return "User profile not found.";
        }
        if (profile == null || profile.isBlank()) {
            return "Cannot set an empty profile.";
        }
        userProfile.rewriteProfile(profile);
        userProfileStore.save(userProfile);
        return "Owner profile updated.";
    }

    @OutlivesTheTurn
    @Tool("Set or update your owner's name (the person you serve).")
    public String updateOwnerName(@P("The owner's name") String name) {
        if (CrewWorkerRefusal.applies(delivery)) {
            return CrewWorkerRefusal.MESSAGE;
        }
        UserProfile userProfile = userProfileStore.load();
        if (userProfile == null) {
            return "User profile not found.";
        }
        if (name == null || name.isBlank()) {
            return "Cannot set an empty name.";
        }
        userProfile.rename(name);
        userProfileStore.save(userProfile);
        return "Owner name set to: " + name;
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
