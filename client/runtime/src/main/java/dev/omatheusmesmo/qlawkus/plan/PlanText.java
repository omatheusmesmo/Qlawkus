package dev.omatheusmesmo.qlawkus.plan;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import dev.omatheusmesmo.qlawkus.approval.ApprovalCards;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummary;
import io.quarkus.logging.Log;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Builds redacted, bounded summaries and plan text for the owner, and flags arguments referencing earlier steps. */
final class PlanText {

    static final int SUMMARY_MAX_CHARS = 200;
    static final int ARGUMENTS_MAX_CHARS = 160;
    static final int MAX_PLAN_CHARS = 3500;

    private static final int SHORTEST_LINE_CHARS = 60;

    private static final String ELLIPSIS = "...";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern PLACEHOLDER_TOKEN = Pattern.compile("(?i)(?:\\{\\{|\\$\\{|<[^>]{1,40}>)");
    private static final Pattern STEP_REFERENCE = Pattern.compile("(?i)\\bstep[\\s_#]*\\d+\\b");
    private static final Pattern DEPENDENCY_WORD = Pattern.compile(
            "(?i)\\b(?:tbd|placeholder|from_previous|previous_result)\\b");

    private PlanText() {
    }

    static String summarize(String tool, String rawArguments, Iterable<ApprovalSummary> summaries,
            UnaryOperator<String> redactor) {
        JsonNode parsed = parse(rawArguments);
        for (ApprovalSummary summary : summaries) {
            try {
                Optional<ApprovalEffect> effect = summary.describe(tool, parsed);
                if (effect.isPresent()) {
                    return bound(clean(redactor.apply(effect.get().summary())), SUMMARY_MAX_CHARS);
                }
            } catch (RuntimeException failure) {
                Log.warnf("Plan summary for %s failed (%s)", tool, failure.getClass().getSimpleName());
            }
        }
        return "Run " + tool;
    }

    static boolean mayDependOnEarlier(String rawArguments, List<PlanStep> earlier) {
        if (earlier.isEmpty() || rawArguments == null || rawArguments.isBlank()) {
            return false;
        }
        if (PLACEHOLDER_TOKEN.matcher(rawArguments).find()
                || STEP_REFERENCE.matcher(rawArguments).find()
                || DEPENDENCY_WORD.matcher(rawArguments).find()) {
            return true;
        }
        String lower = rawArguments.toLowerCase(Locale.ROOT);
        for (PlanStep step : earlier) {
            String name = step.tool();
            if (name != null && name.length() >= 4 && lower.contains(name.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Every step is always listed, because approving runs all of them: a plan that is too long first loses the arguments,
     * and then the end of each line.
     */
    static String render(PendingPlan plan, Instant now, UnaryOperator<String> redactor) {
        int total = plan.steps().size();
        String header = "Plan (" + total + (total == 1 ? " step" : " steps") + ", expires in "
                + ApprovalCards.relative(Duration.between(now, plan.expiresAt())) + "):\n";
        String footer = footer(plan);
        int room = MAX_PLAN_CHARS - header.length() - footer.length();
        String steps = lines(plan, redactor, true, Integer.MAX_VALUE);
        if (steps.length() > room) {
            steps = lines(plan, redactor, false, Integer.MAX_VALUE);
        }
        if (steps.length() > room) {
            steps = lines(plan, redactor, false, Math.max(SHORTEST_LINE_CHARS, room / total - 1));
        }
        return header + steps + footer;
    }

    private static String lines(PendingPlan plan, UnaryOperator<String> redactor, boolean withArguments, int maxLine) {
        return plan.steps().stream().map(step -> formatStep(step, redactor, withArguments, maxLine) + "\n")
                .collect(Collectors.joining());
    }

    private static String footer(PendingPlan plan) {
        String note = plan.hasDependentSteps()
                ? "Note: steps marked [may differ at run time] appear to reference earlier steps.\n"
                : "";
        return note + "Reply /plan approve to run these steps in order, or /plan discard to drop them.";
    }

    private static String formatStep(PlanStep step, UnaryOperator<String> redactor, boolean withArguments, int maxLine) {
        String mark = step.mayDiffer() ? " [may differ at run time]" : "";
        String line = step.number() + ". " + step.tool() + " - "
                + bound(clean(redactor.apply(step.summary())), SUMMARY_MAX_CHARS);
        String arguments = bound(clean(redactor.apply(step.arguments())), ARGUMENTS_MAX_CHARS);
        if (withArguments && !arguments.isEmpty() && !"{}".equals(arguments)) {
            line += " " + arguments;
        }
        return bound(line, Math.max(SHORTEST_LINE_CHARS, maxLine - mark.length())) + mark;
    }

    static String clean(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("\\s+", " ").strip();
    }

    static String bound(String text, int maxChars) {
        if (text.length() <= maxChars) {
            return text;
        }
        return text.substring(0, Math.max(0, maxChars - ELLIPSIS.length())) + ELLIPSIS;
    }

    private static JsonNode parse(String rawArguments) {
        if (rawArguments == null || rawArguments.isBlank()) {
            return JSON.createObjectNode();
        }
        try {
            return JSON.readTree(rawArguments);
        } catch (JacksonException failure) {
            return JSON.createObjectNode();
        }
    }
}
