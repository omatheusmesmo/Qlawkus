package dev.omatheusmesmo.qlawkus.agent.ledger;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.omatheusmesmo.qlawkus.text.Trailing;

/**
 * Deterministic checkpoint built from a {@link TaskLedger.Snapshot} without calling a model. Holds the five
 * mandatory sections ({@code Objective}, {@code Done}, {@code Blocked by}, {@code Next}, {@code Files}) and merges
 * with any model summary so ledger-known sections always win over model text across compaction.
 */
public record TaskCheckpoint(
        int round,
        String objective,
        String done,
        String blockedBy,
        String next,
        String files) {

    public static final String OBJECTIVE_SECTION = "Objective";
    public static final String DONE_SECTION = "Done";
    public static final String BLOCKED_BY_SECTION = "Blocked by";
    public static final String NEXT_SECTION = "Next";
    public static final String FILES_SECTION = "Files";

    public static final List<String> MANDATORY_SECTIONS = List.of(OBJECTIVE_SECTION, DONE_SECTION, BLOCKED_BY_SECTION,
            NEXT_SECTION, FILES_SECTION);

    private static final String NONE = "(none)";
    private static final String NOTES = "Notes";
    private static final Pattern MARKDOWN_HEADING = Pattern.compile("#{1,6}+(.+)");
    private static final Pattern INLINE_HEADING = Pattern
            .compile("(Objective|Done|Blocked by|Next|Files|Notes)\\s*+:(.*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern SUMMARY_MARKER = Pattern
            .compile("<(/?)conversation_summary([^>]*)>?", Pattern.CASE_INSENSITIVE);

    /**
     * Builds a checkpoint snapshot from recorded tool state. Never performs I/O or model calls.
     */
    public static TaskCheckpoint fromLedger(
            TaskLedger.Snapshot snapshot,
            String objective,
            String next,
            int round) {
        String objectiveText = defuse(sanitizeLine(objective));
        List<String> doneLines = new ArrayList<>();
        snapshot.filesEdited().reversed()
                .forEach(edit -> doneLines.add("- edited " + defuse(edit.path()) + " (step " + edit.step() + ")"));
        snapshot.commands().reversed().stream()
                .filter(command -> command.exitCode() == 0)
                .forEach(command -> doneLines.add(
                        "- ran `" + defuse(command.line()) + "` (exit 0, step " + command.step() + ")"));
        snapshot.created().forEach(url -> doneLines.add("- created " + defuse(url)));

        String blockedByText = snapshot.lastVerification()
                .filter(verification -> !verification.passed())
                .map(verification -> "`" + defuse(verification.kind()) + "` failed at step " + verification.step()
                        + (verification.failingLine().isEmpty() ? "" : ": " + defuse(verification.failingLine())))
                .orElse("");

        String nextText = defuse(sanitizeLine(next));

        Set<String> filesSet = new LinkedHashSet<>();
        snapshot.filesEdited().reversed().forEach(edit -> filesSet.add("- " + defuse(edit.path())));
        snapshot.filesRead().reversed().forEach(read -> filesSet.add("- " + defuse(read.path())));

        return new TaskCheckpoint(
                round,
                objectiveText,
                String.join("\n", doneLines),
                blockedByText,
                nextText,
                String.join("\n", filesSet));
    }

    /**
     * Renders all five mandatory sections in fixed order.
     */
    public String render() {
        return formatSections(Map.of(), "");
    }

    /**
     * Merges a model-written summary with this checkpoint. For every mandatory section known to the ledger, the
     * checkpoint wins verbatim; unsectioned model prose is preserved under {@code ## Notes}.
     */
    public String mergeWithModelSummary(String modelSummary) {
        Parsed parsed = parse(modelSummary);
        return formatSections(parsed.sections(), parsed.notes());
    }

    /**
     * Ensures that a model summary carries all five mandatory section headings even when no ledger checkpoint exists.
     */
    public static String ensureMandatorySections(String modelSummary) {
        return new TaskCheckpoint(0, "", "", "", "", "").mergeWithModelSummary(modelSummary);
    }

    private String formatSections(Map<String, String> modelSections, String notes) {
        StringBuilder out = new StringBuilder();
        for (String heading : MANDATORY_SECTIONS) {
            if (!out.isEmpty()) {
                out.append("\n\n");
            }
            String ledgerValue = section(heading);
            String modelValue = modelSections.getOrDefault(heading, "");
            String chosen;
            if (!ledgerValue.isBlank()) {
                chosen = ledgerValue;
            } else if (!modelValue.isBlank()) {
                chosen = defuse(modelValue.strip());
            } else {
                chosen = NONE;
            }
            out.append("## ").append(heading).append('\n').append(chosen);
        }
        String trimmedNotes = notes == null ? "" : notes.strip();
        if (!trimmedNotes.isEmpty()) {
            out.append("\n\n## ").append(NOTES).append('\n').append(defuse(trimmedNotes));
        }
        return out.toString();
    }

    private String section(String heading) {
        return switch (heading) {
            case OBJECTIVE_SECTION -> objective == null ? "" : objective;
            case DONE_SECTION -> done == null ? "" : done;
            case BLOCKED_BY_SECTION -> blockedBy == null ? "" : blockedBy;
            case NEXT_SECTION -> next == null ? "" : next;
            case FILES_SECTION -> files == null ? "" : files;
            default -> "";
        };
    }

    private record Parsed(Map<String, String> sections, String notes) {
    }

    private static Parsed parse(String modelSummary) {
        Map<String, StringBuilder> buckets = new LinkedHashMap<>();
        StringBuilder notes = new StringBuilder();
        if (modelSummary == null || modelSummary.isBlank()) {
            return new Parsed(Map.of(), "");
        }
        String currentSection = NOTES;
        for (String rawLine : modelSummary.split("\\R")) {
            String trimmed = rawLine.strip();
            String matchedSection = null;
            String remainder = "";

            Matcher md = MARKDOWN_HEADING.matcher(trimmed);
            if (md.matches()) {
                String headingText = md.group(1).strip();
                Matcher inlineMarkdown = INLINE_HEADING.matcher(headingText);
                if (inlineMarkdown.matches()) {
                    matchedSection = canonicalHeading(inlineMarkdown.group(1));
                    remainder = inlineMarkdown.group(2).strip();
                } else {
                    matchedSection = canonicalHeading(Trailing.without(headingText, ':').strip());
                }
            }
            if (matchedSection == null) {
                Matcher inline = INLINE_HEADING.matcher(trimmed);
                if (inline.matches()) {
                    matchedSection = canonicalHeading(inline.group(1));
                    remainder = inline.group(2).strip();
                }
            }
            if (matchedSection != null) {
                currentSection = matchedSection;
                if (!remainder.isEmpty()) {
                    appendLine(NOTES.equals(currentSection) ? notes
                            : buckets.computeIfAbsent(currentSection, ignored -> new StringBuilder()), remainder);
                }
            } else {
                appendLine(NOTES.equals(currentSection) ? notes
                        : buckets.computeIfAbsent(currentSection, ignored -> new StringBuilder()), rawLine);
            }
        }
        Map<String, String> result = new LinkedHashMap<>();
        buckets.forEach((key, value) -> result.put(key, value.toString().strip()));
        return new Parsed(result, notes.toString().strip());
    }

    private static void appendLine(StringBuilder builder, String line) {
        if (line.isBlank() && builder.isEmpty()) {
            return;
        }
        if (!builder.isEmpty()) {
            builder.append('\n');
        }
        builder.append(line);
    }

    private static String canonicalHeading(String heading) {
        String normalized = heading.toLowerCase(Locale.ROOT);
        for (String mandatory : MANDATORY_SECTIONS) {
            if (mandatory.toLowerCase(Locale.ROOT).equals(normalized)) {
                return mandatory;
            }
        }
        if ("notes".equals(normalized)) {
            return NOTES;
        }
        return null;
    }

    private static String sanitizeLine(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").strip();
    }

    private static String defuse(String text) {
        if (text == null) {
            return "";
        }
        return SUMMARY_MARKER.matcher(TaskLedger.defuseMarkers(text)).replaceAll("[$1conversation_summary$2]");
    }
}
