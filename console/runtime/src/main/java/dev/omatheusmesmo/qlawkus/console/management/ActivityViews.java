package dev.omatheusmesmo.qlawkus.console.management;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityKind;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;

/**
 * Pure view mapping for the console Activity page. Maps {@link ActivityEntry} records to display
 * rows and links runs that hold pending approvals to the Approvals queue.
 */
final class ActivityViews {

    private static final String APPROVAL_ANCHOR = "/console/approvals#approval-";
    private static final String CREW_PATH = "/console/crews/";
    private static final String MANUAL_PREFIX = "manual-";
    private static final long WINDOW_PADDING_MILLIS = 2_000L;

    private static final Set<String> OK_OUTCOMES = Set.of(
            "ok", "done", "sent", "queued", "notified", "observed", "stored", "reembedded");
    private static final Set<String> ERR_OUTCOMES = Set.of(
            "failed", "timeout", "turn_failed", "delivery_failed", "observation_failed",
            "storage_unavailable", "abandoned");

    private ActivityViews() {
    }

    static List<ActivityRow> rows(List<ActivityEntry> entries, List<ApprovalRequest> approvals,
            ZoneId zone, boolean crewsEnabled, boolean waitingOnly) {
        List<ApprovalRequest> pending = approvals.stream()
                .filter(request -> request.status() == ApprovalStatus.PENDING)
                .toList();
        Map<Integer, List<ApprovalRequest>> matched = matchApprovals(entries, pending);
        List<ActivityRow> result = new ArrayList<>(entries.size());
        for (int i = 0; i < entries.size(); i++) {
            ActivityEntry entry = entries.get(i);
            List<ApprovalRequest> entryApprovals = matched.getOrDefault(i, List.of());
            boolean waiting = !entryApprovals.isEmpty();
            if (waitingOnly && !waiting) {
                continue;
            }
            String crewHref = entry.kind() == ActivityKind.CREW && crewsEnabled
                    ? CREW_PATH + entry.name()
                    : null;
            String waitingLabel = waiting
                    ? (entryApprovals.size() == 1 ? "Waiting on you" : "Waiting on you (" + entryApprovals.size() + ")")
                    : "";
            String approvalHref = waiting ? APPROVAL_ANCHOR + entryApprovals.getFirst().id() : null;
            result.add(new ActivityRow(
                    TimeLabel.of(entry.when(), zone),
                    kindLabel(entry.kind()),
                    entry.name(),
                    crewHref,
                    entry.outcome(),
                    outcomeTone(entry.outcome()),
                    duration(entry.durationMs()),
                    entry.destination() == null ? "-" : entry.destination(),
                    waiting,
                    waitingLabel,
                    approvalHref));
        }
        return List.copyOf(result);
    }

    static List<ActivityFilterOption> kindOptions(ActivityKind selected) {
        List<ActivityFilterOption> options = new ArrayList<>();
        options.add(new ActivityFilterOption("", "All kinds", selected == null));
        for (ActivityKind kind : ActivityKind.values()) {
            options.add(new ActivityFilterOption(kind.name(), kindLabel(kind), kind == selected));
        }
        return List.copyOf(options);
    }

    static List<ActivityFilterOption> outcomeOptions(List<ActivityEntry> entries, String selected) {
        TreeSet<String> values = new TreeSet<>();
        for (ActivityEntry entry : entries) {
            values.add(entry.outcome());
        }
        if (selected != null && !selected.isBlank()) {
            values.add(selected.strip().toLowerCase(Locale.ROOT));
        }
        List<ActivityFilterOption> options = new ArrayList<>();
        options.add(new ActivityFilterOption("", "All outcomes", selected == null || selected.isBlank()));
        for (String value : values) {
            options.add(new ActivityFilterOption(value, value, value.equalsIgnoreCase(selected)));
        }
        return List.copyOf(options);
    }

    static String kindLabel(ActivityKind kind) {
        return switch (kind) {
            case SCHEDULED_TASK -> "Scheduled task";
            case HEARTBEAT -> "Heartbeat";
            case ROUTINE -> "Routine";
            case CREW -> "Crew";
            case JOB -> "Job";
            case TRIGGER -> "Trigger";
        };
    }

    static String duration(long millis) {
        long safe = Math.max(0L, millis);
        if (safe < 1_000L) {
            return safe + " ms";
        }
        if (safe < 60_000L) {
            return String.format(Locale.ROOT, "%.1f s", safe / 1_000.0);
        }
        long seconds = safe / 1_000L;
        if (seconds < 3_600L) {
            return String.format(Locale.ROOT, "%dm %02ds", seconds / 60L, seconds % 60L);
        }
        return String.format(Locale.ROOT, "%dh %02dm", seconds / 3_600L, (seconds % 3_600L) / 60L);
    }

    private static String outcomeTone(String outcome) {
        String base = outcome != null && outcome.startsWith(MANUAL_PREFIX)
                ? outcome.substring(MANUAL_PREFIX.length())
                : outcome;
        if (OK_OUTCOMES.contains(base)) {
            return "ok";
        }
        if (ERR_OUTCOMES.contains(base)) {
            return "err";
        }
        return "";
    }

    private static Map<Integer, List<ApprovalRequest>> matchApprovals(List<ActivityEntry> entries,
            List<ApprovalRequest> pending) {
        Map<Integer, List<ApprovalRequest>> matched = new HashMap<>();
        if (pending.isEmpty() || entries.isEmpty()) {
            return matched;
        }
        for (ApprovalRequest request : pending) {
            String memoryId = request.memoryId();
            if (memoryId == null || memoryId.isBlank()) {
                continue;
            }
            List<Integer> crewMatches = new ArrayList<>();
            List<Integer> windowMatches = new ArrayList<>();
            Integer latestConversationMatch = null;
            for (int i = 0; i < entries.size(); i++) {
                ActivityEntry entry = entries.get(i);
                if (entry.conversationId() == null) {
                    continue;
                }
                if (entry.kind() == ActivityKind.CREW) {
                    if (memoryId.startsWith(entry.conversationId() + "-")) {
                        crewMatches.add(i);
                    }
                    continue;
                }
                if (entry.conversationId().equals(memoryId)) {
                    if (latestConversationMatch == null) {
                        latestConversationMatch = i;
                    }
                    if (withinWindow(entry, request.createdAt())) {
                        windowMatches.add(i);
                    }
                }
            }
            for (Integer idx : crewMatches) {
                matched.computeIfAbsent(idx, ignored -> new ArrayList<>()).add(request);
            }
            if (!windowMatches.isEmpty()) {
                for (Integer idx : windowMatches) {
                    matched.computeIfAbsent(idx, ignored -> new ArrayList<>()).add(request);
                }
            } else if (latestConversationMatch != null) {
                matched.computeIfAbsent(latestConversationMatch, ignored -> new ArrayList<>()).add(request);
            }
        }
        return matched;
    }

    private static boolean withinWindow(ActivityEntry entry, Instant createdAt) {
        if (createdAt == null) {
            return false;
        }
        Instant start = entry.when().minusMillis(entry.durationMs() + WINDOW_PADDING_MILLIS);
        Instant end = entry.when().plusMillis(WINDOW_PADDING_MILLIS);
        return !createdAt.isBefore(start) && !createdAt.isAfter(end);
    }
}
