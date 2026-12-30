package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnGates;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnQuestion;
import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolGroups;

/**
 * Passive distillation of procedural memory: after each completed turn, decides without a model whether it can hold a
 * procedure at all, and hands it to {@link SkillDistiller} when it can. Mirrors {@link SemanticExtractorObserver}, which
 * mines declarative facts. Runs channel-agnostically on {@link ChatCompletedEvent}, and never on a turn a program
 * started: nobody asked for a scheduled one, and one resumed after an approval holds half a procedure.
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
    private static final String COGNITION = "cognition";

    /** The outcome of a turn that was not judged because the day already has its new skills. */
    private static final String CAPPED = "capped";

    /** The outcome of a turn that was not judged because there are as many skills as allowed. */
    private static final String FULL = "full";

    private final SkillsConfig config;
    private final TurnGates turnGates;
    private final ToolAccessRegistry access;
    private final SkillLimit limit;
    private final ExtractionBudget budget;
    private final SkillDistiller distiller;
    private final AgentMeters meters;

    @Inject
    public SkillExtractorObserver(SkillsConfig config, TurnGates turnGates, ToolAccessRegistry access,
            SkillLimit limit, ExtractionBudget budget, SkillDistiller distiller, AgentMeters meters) {
        this.config = config;
        this.turnGates = turnGates;
        this.access = access;
        this.limit = limit;
        this.budget = budget;
        this.distiller = distiller;
        this.meters = meters;
    }

    void onChatCompleted(@ObservesAsync ChatCompletedEvent event) {
        if (!config.extractor().enabled()) {
            return;
        }
        List<ChatMessage> turn = LatestTurn.messages(event.messages());
        if (turn.isEmpty() || LatestTurn.startedByProgram(turn).isPresent() || holdsNoProcedure(turn)) {
            return;
        }
        if (limit.stopsLearning()) {
            meters.skillExtraction(FULL);
            return;
        }
        if (budget.isSpent()) {
            meters.skillExtraction(CAPPED);
            return;
        }
        if (!turnGates.worthIt(QUESTION, turn)) {
            return;
        }
        meters.skillExtraction(distiller.distill(event.messages()).tag());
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
     * Reading or writing a file is not a step, and neither is a reminder, which the scheduler keeps, or a look into the
     * agent's own memory and skills: the answer only repeats what the owner asked for. A tool the build does not know, such as
     * one of an MCP server, is.
     */
    private boolean isStep(ToolExecutionResultMessage call) {
        return access.entry(call.toolName()).map(tool -> switch (ToolGroups.of(tool)) {
            case SHELL -> tool.accessClass() == AccessClass.EXECUTE;
            case SCHEDULER, COGNITION -> false;
            default -> true;
        }).orElse(true);
    }
}
