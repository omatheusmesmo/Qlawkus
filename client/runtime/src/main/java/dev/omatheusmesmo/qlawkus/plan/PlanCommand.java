package dev.omatheusmesmo.qlawkus.plan;

import java.util.Locale;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.PreModelHandler;

/**
 * The owner's {@code /plan} command on every channel and in the console chat. Answered before the model runs so
 * plan approvals and discards can never be invoked by the model.
 */
@ApplicationScoped
public class PlanCommand implements PreModelHandler {

    private static final String COMMAND = "/plan";
    private static final String USAGE = "Usage: /plan, /plan off, /plan approve, /plan discard or /plan status.";
    private static final String ENABLED = "Plan mode is on for this conversation. Read tools run normally; changing tools "
            + "are recorded as steps until you reply /plan approve or /plan discard. Write /plan off to turn it off.";
    private static final String NOT_SAVED = " The switch could not be saved, so a restart would turn it off.";
    private static final String DISABLED = "Plan mode is off for this conversation.";
    private static final String STILL_ENABLED = "The change could not be saved, so plan mode stays on.";

    private final PlanMode planMode;
    private final PlanRun planRun;
    private final AgentDeliveryContext delivery;

    @Inject
    public PlanCommand(PlanMode planMode, PlanRun planRun, AgentDeliveryContext delivery) {
        this.planMode = planMode;
        this.planRun = planRun;
        this.delivery = delivery;
    }

    @Override
    public boolean claims(String text) {
        if (text == null) {
            return false;
        }
        String message = text.strip();
        return message.regionMatches(true, 0, COMMAND, 0, COMMAND.length())
                && (message.length() == COMMAND.length() || Character.isWhitespace(message.charAt(COMMAND.length())));
    }

    @Override
    public String handle(String text) {
        String conversation = delivery.memoryId();
        String argument = text.strip().substring(COMMAND.length()).strip().toLowerCase(Locale.ROOT);
        return switch (argument) {
            case "" -> enable(conversation);
            case "off" -> disable(conversation);
            case "approve" -> planRun.approve(conversation, planMode.shownVersion(conversation), delivery.snapshot()).report();
            case "discard" -> discard(conversation);
            case "status" -> status(conversation);
            default -> USAGE;
        };
    }

    private String enable(String conversation) {
        boolean saved = planMode.enable(conversation);
        String reply = saved ? ENABLED : ENABLED + NOT_SAVED;
        return planMode.show(conversation).map(plan -> reply + "\n\n" + plan).orElse(reply);
    }

    private String disable(String conversation) {
        if (!planMode.isEnabled(conversation)) {
            return DISABLED;
        }
        if (!planMode.disable(conversation)) {
            return STILL_ENABLED;
        }
        Optional<PendingPlan> waiting = planMode.pending(conversation);
        if (waiting.isPresent()) {
            int count = waiting.get().steps().size();
            return DISABLED + " A pending plan with " + count + (count == 1 ? " step" : " steps")
                    + " is still waiting: reply /plan approve or /plan discard.";
        }
        return DISABLED;
    }

    private String discard(String conversation) {
        return switch (planMode.discard(conversation)) {
            case DISCARDED -> "Pending plan discarded. Nothing was run.";
            case EXPIRED -> "The pending plan had already expired. Nothing was run.";
            case NONE -> "No pending plan to discard.";
        };
    }

    private String status(String conversation) {
        String state = planMode.isEnabled(conversation) ? "Plan mode is on." : "Plan mode is off.";
        Optional<String> waiting = planMode.show(conversation);
        if (waiting.isPresent()) {
            return state + "\n\n" + waiting.get();
        }
        if (planMode.hasExpiredPlan(conversation)) {
            return state + " The previous plan expired and will not run.";
        }
        return state + " No pending plan.";
    }
}
