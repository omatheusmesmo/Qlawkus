package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import org.eclipse.microprofile.faulttolerance.exceptions.BulkheadException;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnGates;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnQuestion;
import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolGroups;
import io.quarkus.logging.Log;

/**
 * Passive distillation of procedural memory: after each completed turn, asks the model whether a
 * reusable procedure emerged in it and, if so, saves it as a skill. Mirrors
 * {@link SemanticExtractorObserver} (which mines declarative facts); this mines actionable how-to
 * knowledge. Runs channel-agnostically on {@link ChatCompletedEvent}.
 */
@ApplicationScoped
public class SkillExtractorObserver {

    static final TurnQuestion QUESTION = new TurnQuestion("reusable-procedure",
            "Does this exchange show a multi-step procedure the user is likely to want to repeat?");

    /** What was said in a turn this short does not hold the steps of a procedure. */
    static final int SHORT_EXCHANGE_CHARS = 200;

    /** One tool call, such as running a command, is not a procedure, whatever it returned. */
    static final int MIN_STEPS = 2;

    /** Work on files alone is worth a look only when it took this many calls. */
    static final int MANY_CALLS = 5;

    private static final String SHELL = "shell";
    private static final String SCHEDULER = "task";

    private final ChatModel chatModel;
    private final SkillStore skillStore;
    private final SkillsConfig config;
    private final TurnGates turnGates;
    private final ToolAccessRegistry access;
    private final OutsideContent outside;

    @Inject
    public SkillExtractorObserver(ChatModel chatModel, SkillStore skillStore, SkillsConfig config, TurnGates turnGates,
            ToolAccessRegistry access, OutsideContent outside) {
        this.chatModel = chatModel;
        this.skillStore = skillStore;
        this.config = config;
        this.turnGates = turnGates;
        this.access = access;
        this.outside = outside;
    }

    void onChatCompleted(@ObservesAsync ChatCompletedEvent event) {
        if (!config.extractor().enabled()) {
            return;
        }
        List<ChatMessage> turn = LatestTurn.messages(event.messages());
        if (turn.isEmpty() || holdsNoProcedure(turn)) {
            return;
        }
        if (!turnGates.worthIt(QUESTION, turn)) {
            return;
        }
        extractAndStore(event.messages());
    }

    private boolean holdsNoProcedure(List<ChatMessage> turn) {
        List<ToolExecutionResultMessage> calls = turn.stream().filter(ToolExecutionResultMessage.class::isInstance)
                .map(ToolExecutionResultMessage.class::cast).toList();
        long steps = calls.stream().filter(this::isStep).count();
        if (steps >= MIN_STEPS || calls.size() >= MANY_CALLS) {
            return false;
        }
        boolean onlyUpkeep = steps == 0 && !calls.isEmpty();
        List<ChatMessage> said = onlyUpkeep ? List.of(turn.getFirst()) : LatestTurn.exchange(turn);
        return LatestTurn.transcript(said).length() <= SHORT_EXCHANGE_CHARS;
    }

    /**
     * Reading or writing a file is not a step, and neither is a reminder, which the scheduler keeps: the answer to
     * either only repeats what the owner asked for. A tool the build does not know, such as one of an MCP server, is.
     */
    private boolean isStep(ToolExecutionResultMessage call) {
        return access.entry(call.toolName()).map(tool -> switch (ToolGroups.of(tool)) {
            case SHELL -> tool.accessClass() == AccessClass.EXECUTE;
            case SCHEDULER -> false;
            default -> true;
        }).orElse(true);
    }

    /** Distills the last turn of {@code messages}. */
    public Optional<Skill> extractAndStore(List<ChatMessage> messages) {
        try {
            String conversation = LatestTurn.transcript(LatestTurn.messages(messages));
            String prompt = """
                    You curate an agent's reusable skills (procedural how-to knowledge).
                    Review the conversation and decide whether it established a REUSABLE procedure: a way to
                    accomplish a recurring task that would be worth following again. Ignore one-off chatter,
                    facts about the user, and anything ephemeral.

                    If a reusable procedure emerged, respond EXACTLY in this format:
                    SKILL: <short-kebab-case-name>
                    DESCRIPTION: <one concise line>
                    ---
                    <the procedure as ordered Markdown steps>

                    Otherwise respond with exactly: NONE

                    Conversation:
                    %s""".formatted(conversation);

            Optional<Skill> skill = parse(WorkloadContext.callAs(WorkloadContext.BATCH,
                    () -> chatModel.chat(prompt)))
                    .map(learned -> outside.sinceTheOwnerWrote(messages).isEmpty() ? learned
                            : new Skill(learned.name(), learned.description(), OutsideMarks.onSkill(learned.body())));
            skill.ifPresent(s -> {
                skillStore.save(s);
                Log.infof("Skill distilled: %s", s.name());
            });
            return skill;
        } catch (BulkheadException busy) {
            Log.info("Skipped skill distillation because the background model is busy");
            return Optional.empty();
        } catch (Exception e) {
            Log.errorf(e, "Failed to distill skill from conversation");
            return Optional.empty();
        }
    }

    static Optional<Skill> parse(String response) {
        if (response == null) {
            return Optional.empty();
        }
        String trimmed = response.strip();
        if (trimmed.isEmpty() || trimmed.equalsIgnoreCase("NONE")
                || !trimmed.regionMatches(true, 0, "SKILL:", 0, "SKILL:".length())) {
            return Optional.empty();
        }

        String name = null;
        String description = null;
        StringBuilder body = new StringBuilder();
        boolean inBody = false;
        for (String line : trimmed.split("\n")) {
            if (!inBody && line.strip().equals("---")) {
                inBody = true;
                continue;
            }
            if (inBody) {
                body.append(line).append('\n');
            } else if (line.regionMatches(true, 0, "SKILL:", 0, "SKILL:".length())) {
                name = line.substring(line.indexOf(':') + 1).strip();
            } else if (line.regionMatches(true, 0, "DESCRIPTION:", 0, "DESCRIPTION:".length())) {
                description = line.substring(line.indexOf(':') + 1).strip();
            }
        }
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new Skill(name, description == null ? "" : description, body.toString().strip()));
    }
}
