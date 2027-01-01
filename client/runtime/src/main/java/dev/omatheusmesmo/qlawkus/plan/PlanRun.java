package dev.omatheusmesmo.qlawkus.plan;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.PermissionPolicy;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

/**
 * Executes an approved plan in order through each tool's guarded executor so permission checks, approval gates
 * and guards still apply. Stops at the first denial, approval hold or failure and appends a deterministic report
 * with {@code completesTurn=false} without calling the model.
 */
@ApplicationScoped
public class PlanRun {

    private static final int DETAIL_MAX_CHARS = 120;

    public enum Status {
        COMPLETED,
        PAUSED_FOR_APPROVAL,
        DENIED,
        FAILED,
        EXPIRED,
        CHANGED,
        NONE
    }

    public enum StepStatus {
        RAN("ran"),
        WAITING_APPROVAL("waiting for approval"),
        DENIED("denied"),
        FAILED("failed"),
        NOT_RUN("not run");

        private final String label;

        StepStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public record StepOutcome(PlanStep step, StepStatus status, String detail) {
    }

    public record Result(Status status, String report, List<StepOutcome> steps) {

        public Result {
            steps = List.copyOf(steps);
        }
    }

    private final PlanMode planMode;
    private final PermissionPolicy permissions;
    private final PlanToolExecutors toolExecutors;
    private final WorkingMemoryStore memory;
    private final AgentDeliveryContext delivery;
    private final UnaryOperator<String> redactor;

    @Inject
    public PlanRun(PlanMode planMode, PermissionPolicy permissions, PlanToolExecutors toolExecutors,
            WorkingMemoryStore memory, AgentDeliveryContext delivery, SecretRedactor redactor) {
        this(planMode, permissions, toolExecutors, memory, delivery, redactor::redact);
    }

    public PlanRun(PlanMode planMode, PermissionPolicy permissions, PlanToolExecutors toolExecutors,
            WorkingMemoryStore memory, AgentDeliveryContext delivery, UnaryOperator<String> redactor) {
        this.planMode = planMode;
        this.permissions = permissions;
        this.toolExecutors = toolExecutors;
        this.memory = memory;
        this.delivery = delivery;
        this.redactor = redactor;
    }

    /** Runs the plan when it is still the one in {@code seenVersion}, the last the owner saw. */
    public Result approve(String conversation, String seenVersion, AgentDeliveryContext.Snapshot origin) {
        return switch (planMode.takeForRun(conversation, seenVersion)) {
            case PlanMode.TakeResult.None ignored -> new Result(Status.NONE, "No pending plan to approve.", List.of());
            case PlanMode.TakeResult.Expired ignored ->
                new Result(Status.EXPIRED, "The pending plan expired. Nothing was run.", List.of());
            case PlanMode.TakeResult.Changed ignored -> new Result(Status.CHANGED,
                    "The plan changed after you last saw it, so nothing was run.\n\n"
                            + planMode.show(conversation).orElse("No pending plan to approve."),
                    List.of());
            case PlanMode.TakeResult.Found found -> execute(conversation, found.plan(), origin);
        };
    }

    private Result execute(String conversation, PendingPlan plan, AgentDeliveryContext.Snapshot origin) {
        List<PlanStep> steps = plan.steps();
        List<StepOutcome> outcomes = new ArrayList<>(steps.size());
        Status status = Status.COMPLETED;
        AgentDeliveryContext.Snapshot previous = delivery.snapshot();
        AgentDeliveryContext.Snapshot effective = origin == null
                ? new AgentDeliveryContext.Snapshot(conversation, null, null, null, false)
                : new AgentDeliveryContext.Snapshot(conversation, origin.providerId(), origin.chatId(),
                        origin.authenticatedOwner(), false, origin.threadId());
        delivery.restore(effective);
        try {
            for (int index = 0; index < steps.size(); index++) {
                PlanStep step = steps.get(index);
                StepOutcome outcome = runStep(conversation, step);
                outcomes.add(outcome);
                if (outcome.status() != StepStatus.RAN) {
                    status = switch (outcome.status()) {
                        case WAITING_APPROVAL -> Status.PAUSED_FOR_APPROVAL;
                        case DENIED -> Status.DENIED;
                        default -> Status.FAILED;
                    };
                    for (int rest = index + 1; rest < steps.size(); rest++) {
                        outcomes.add(new StepOutcome(steps.get(rest), StepStatus.NOT_RUN, ""));
                    }
                    break;
                }
            }
        } finally {
            delivery.restore(previous);
        }
        if (memory != null) {
            memory.appendMessages(conversation, List.of(AiMessage.from(formatReport(status, outcomes, false))), false);
        }
        return new Result(status, formatReport(status, outcomes, true), outcomes);
    }

    private StepOutcome runStep(String conversation, PlanStep step) {
        boolean gated = planMode.isGatedTool(step.tool());
        if (gated && permissions.levelOf(step.tool()) == PermissionLevel.DENY) {
            return new StepOutcome(step, StepStatus.DENIED, "denied by permission policy");
        }
        Optional<ToolExecutor> executor = gated
                ? toolExecutors.guardedExecutor(step.tool())
                : planMode.serviceExecutor(step.tool());
        if (executor.isEmpty()) {
            return new StepOutcome(step, StepStatus.FAILED, "tool is not available");
        }
        ToolExecutionRequest request = ToolExecutionRequest.builder()
                .name(step.tool())
                .arguments(step.arguments())
                .build();
        InvocationContext context = InvocationContext.builder().chatMemoryId(conversation).build();
        AtomicReference<ToolOutcome> observed = new AtomicReference<>();
        ToolExecutionResult result;
        try (ToolCallOutcome.Scope ignored = ToolCallOutcome.observe(value -> observed.compareAndSet(null, value));
                PlanMode.Scope running = PlanMode.runningPlan()) {
            result = executor.get().executeWithContext(request, context);
        } catch (RuntimeException failure) {
            String message = failure.getMessage();
            String reason = failure.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
            return new StepOutcome(step, StepStatus.FAILED, detail(reason));
        }
        ToolOutcome outcome = observed.get();
        if (outcome == ToolOutcome.HELD) {
            return new StepOutcome(step, StepStatus.WAITING_APPROVAL, "approval card queued");
        }
        if (outcome == ToolOutcome.REFUSED) {
            return new StepOutcome(step, StepStatus.DENIED, detail(textOf(result, "refused")));
        }
        if (outcome == ToolOutcome.ERROR || (result != null && result.isError())) {
            return new StepOutcome(step, StepStatus.FAILED, detail(textOf(result, "failed")));
        }
        return new StepOutcome(step, StepStatus.RAN, detail(textOf(result, "ok")));
    }

    /**
     * The details are for the owner only. They come from what the tools returned, which someone else may have written, and
     * the model would read them in the conversation as its own words.
     */
    private String formatReport(Status status, List<StepOutcome> outcomes, boolean withDetails) {
        int total = outcomes.size();
        long ran = outcomes.stream().filter(item -> item.status() == StepStatus.RAN).count();
        long notRun = outcomes.stream().filter(item -> item.status() == StepStatus.NOT_RUN).count();
        String header = switch (status) {
            case COMPLETED -> "Plan executed (" + ran + "/" + total + " steps ran):";
            case PAUSED_FOR_APPROVAL -> "Plan paused for approval (" + ran + " ran, 1 waiting, "
                    + notRun + " not run):";
            case DENIED -> "Plan stopped because a step was denied (" + ran + " ran, 1 denied, "
                    + notRun + " not run):";
            case FAILED -> "Plan stopped on failure (" + ran + " ran, 1 failed, " + notRun + " not run):";
            case EXPIRED, CHANGED, NONE -> "Nothing was run.";
        };
        StringBuilder out = new StringBuilder(header);
        for (StepOutcome outcome : outcomes) {
            out.append('\n').append(outcome.step().number()).append(". ")
                    .append(outcome.step().tool()).append(" - ").append(outcome.status().label());
            if (withDetails && !outcome.detail().isEmpty()) {
                out.append(" (").append(outcome.detail()).append(')');
            }
        }
        return out.toString();
    }

    private String detail(String text) {
        return PlanText.bound(PlanText.clean(redactor.apply(text)), DETAIL_MAX_CHARS);
    }

    private static String textOf(ToolExecutionResult result, String fallback) {
        if (result == null || result.resultText() == null || result.resultText().isBlank()) {
            return fallback;
        }
        return result.resultText();
    }
}
