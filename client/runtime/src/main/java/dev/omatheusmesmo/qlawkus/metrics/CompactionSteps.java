package dev.omatheusmesmo.qlawkus.metrics;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.quarkiverse.langchain4j.compaction.CompactionReport;

/**
 * The tokens each step of the compaction pipeline removed in one pass. The upstream report carries no per step
 * figure; the pipeline only notes {@code steps applied (tokens after each): [step=tokens, ...]}, so the saving of a
 * step is the previous figure minus its own, starting from the tokens before the pass. A step that grew the history
 * counts as zero. A note with one entry that does not parse yields nothing at all: skipping it would charge its
 * tokens to the step after it. Only step names and numbers are read, never message text, and a note that does not parse yields
 * nothing instead of failing the pass.
 *
 * <p>
 * The note is upstream text, so {@code CompactionStepSavingsTest} runs the real pipeline to catch a change.
 */
public final class CompactionSteps {

    /** What one step removed, in estimated tokens. */
    public record Saving(String step, int tokensSaved) {
    }

    private static final Pattern PIPELINE_NOTE = Pattern
            .compile("^pipeline: steps applied \\(tokens after each\\): \\[(.*)]$");
    private static final Pattern STEP = Pattern.compile("^([a-z0-9][a-z0-9-]*)=(\\d+)$");

    private CompactionSteps() {
    }

    /** The savings of every step the pipeline ran in this pass, in order; empty when the report has no such note. */
    public static List<Saving> of(CompactionReport report) {
        if (report == null || report.notes() == null) {
            return List.of();
        }
        for (String note : report.notes()) {
            Matcher matcher = PIPELINE_NOTE.matcher(note == null ? "" : note);
            if (matcher.matches()) {
                return savings(matcher.group(1), report.tokensBefore());
            }
        }
        return List.of();
    }

    private static List<Saving> savings(String applied, int tokensBefore) {
        List<Saving> savings = new ArrayList<>();
        int previous = tokensBefore;
        for (String entry : applied.split(",")) {
            Matcher step = STEP.matcher(entry.trim());
            if (!step.matches()) {
                return List.of();
            }
            int after = Integer.parseInt(step.group(2));
            savings.add(new Saving(step.group(1), Math.max(0, previous - after)));
            previous = after;
        }
        return List.copyOf(savings);
    }

    /** {@code step=tokens} pairs for a log line. */
    public static String describe(List<Saving> savings) {
        return savings.stream().map(saving -> saving.step() + "=" + saving.tokensSaved()).toList().toString();
    }
}
