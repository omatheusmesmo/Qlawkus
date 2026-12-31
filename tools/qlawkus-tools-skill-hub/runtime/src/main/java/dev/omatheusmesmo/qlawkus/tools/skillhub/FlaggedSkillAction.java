package dev.omatheusmesmo.qlawkus.tools.skillhub;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalGate;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.OwnerAction;
import dev.omatheusmesmo.qlawkus.card.CardLanguage;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.skill.check.SkillFinding;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Asks the owner about a skill the check found something in, in every approval mode, and installs it once they say yes. The
 * yes is for the content they were shown: the skill is read again, and one that has changed is not written.
 */
@ApplicationScoped
public class FlaggedSkillAction implements OwnerAction {

    static final String ACTION_NAME = OwnerAction.PREFIX + "skill-flagged";

    private static final int LONGEST_NAME = 40;
    private static final int LONGEST_SOURCE = 50;
    private static final int LISTED = 10;

    /** How to do the install again once the owner said yes. */
    sealed interface Install permits FromSource, Selected, Update, FromText {
    }

    record FromSource(String source) implements Install {
    }

    record Selected(String source, String candidate) implements Install {
    }

    record Update(String skill) implements Install {
    }

    record FromText(String text) implements Install {
    }

    private final ApprovalGate approvals;
    private final AgentDeliveryContext delivery;
    private final SkillHub skillHub;
    private final SkillStore skillStore;
    private final SkillHubConfig config;

    @Inject
    public FlaggedSkillAction(ApprovalGate approvals, AgentDeliveryContext delivery, SkillHub skillHub, SkillStore skillStore,
            SkillHubConfig config) {
        this.approvals = approvals;
        this.delivery = delivery;
        this.skillHub = skillHub;
        this.skillStore = skillStore;
        this.config = config;
    }

    /** Asks the owner and says so to the model, which is told what the risks are and where, and never the text itself. */
    String ask(SkillHeldException held, Install install) {
        Optional<String> request = approvals.requestOwnerAction(ACTION_NAME, arguments(held, install), preview(held),
                delivery.snapshot());
        ToolCallOutcome.report(request.isPresent() ? ToolOutcome.HELD : ToolOutcome.REFUSED);
        return held.getMessage() + request
                .map(id -> " The owner was asked (request " + id + ") and decides in the chat or on the approvals page of the "
                        + "console. Do not retry; tell them it is waiting and what was found.")
                .orElse(" Too many requests are already waiting for the owner, so they were not asked. Tell them.");
    }

    @Override
    public String name() {
        return ACTION_NAME;
    }

    @Override
    public String run(ApprovalRequest request) {
        if (!config.enabled()) {
            throw new IllegalStateException("the skill hub is disabled");
        }
        JsonNode arguments = JsonMapper.shared().readTree(request.arguments());
        Set<String> accepted = Set.of(arguments.path("digest").asString(""));
        try {
            return "Installed skill: " + switch (install(arguments)) {
                case FromSource(String source) -> skillHub.install(source, accepted).name();
                case Selected(String source, String candidate) -> skillHub
                        .installCandidate(SkillSelection.one(skillHub.discover(source), candidate, source), accepted).name();
                case Update(String skill) -> SkillUpdates.refresh(skillHub, skillStore, skill, accepted).skill().name();
                case FromText(String text) -> skillHub.installText(text, accepted).name();
            };
        } catch (SkillHeldException changed) {
            throw new IllegalStateException("the skill has changed since you were asked, so nothing was written", changed);
        }
    }

    private static boolean hasFindings(ApprovalRequest request) {
        return !JsonMapper.shared().readTree(request.arguments()).path("found").isEmpty();
    }

    @Override
    public Optional<ApprovalEffect> describe(ApprovalRequest request) {
        if (!hasFindings(request)) {
            return Optional.of(new ApprovalEffect("Update a skill that brings other scripts?", request.preview(), "Update",
                    "Keep the installed one"));
        }
        return Optional.of(new ApprovalEffect("Install a skill the check found something in?", request.preview(),
                "Install anyway", "Don't install"));
    }

    @Override
    public Optional<ApprovalEffect> describe(ApprovalRequest request, String language) {
        if (CardLanguage.isPortuguese(language) && !hasFindings(request)) {
            return Optional.of(new ApprovalEffect("Atualizar uma skill que traz outros scripts?", request.preview(),
                    "Atualizar", "Manter a instalada"));
        }
        return CardLanguage.isPortuguese(language)
                ? Optional.of(new ApprovalEffect("Instalar uma skill em que a checagem achou algo?", request.preview(),
                        "Instalar mesmo assim", "Não instalar"))
                : describe(request);
    }

    private static String arguments(SkillHeldException held, Install install) {
        ObjectNode arguments = JsonMapper.shared().createObjectNode().put("name", held.skill()).put("digest", held.digest());
        switch (install) {
            case FromSource(String source) -> arguments.put("source", source);
            case Selected(String source, String candidate) -> arguments.put("source", source).put("candidate", candidate);
            case Update(String skill) -> arguments.put("update", skill);
            case FromText(String text) -> arguments.put("text", text);
        }
        if (!held.changes().isEmpty()) {
            arguments.put("changes", held.changes().describe());
        }
        ArrayNode found = arguments.putArray("found");
        List<SkillFinding> findings = held.findings();
        findings.stream().limit(LISTED).forEach(finding -> found.add(finding.place() + ": " + finding.excerpt()));
        if (findings.size() > LISTED) {
            found.add("and " + (findings.size() - LISTED) + " more");
        }
        return arguments.toString();
    }

    private static Install install(JsonNode arguments) {
        if (arguments.has("text")) {
            return new FromText(arguments.path("text").asString());
        }
        if (arguments.has("update")) {
            return new Update(arguments.path("update").asString());
        }
        String source = arguments.path("source").asString();
        return arguments.has("candidate") ? new Selected(source, arguments.path("candidate").asString())
                : new FromSource(source);
    }

    /** One line, because a card shows no more. All of what was found is in the arguments, which the console shows. */
    private static String preview(SkillHeldException held) {
        List<SkillFinding> findings = held.findings();
        String skill = "Skill '" + shortened(held.skill(), LONGEST_NAME) + "' from "
                + (held.source().isBlank() ? "a pasted text" : shortened(held.source(), LONGEST_SOURCE));
        if (findings.isEmpty()) {
            return skill + ": " + held.changes().describe();
        }
        SkillFinding first = findings.getFirst();
        return skill
                + (findings.size() == 1 ? "" : " (" + findings.size() + " findings, all in the console)") + ": "
                + first.place() + ": " + first.excerpt();
    }

    private static String shortened(String text, int longest) {
        return text.length() <= longest ? text : text.substring(0, longest - 3) + "...";
    }
}
