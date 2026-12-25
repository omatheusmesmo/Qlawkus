package dev.omatheusmesmo.qlawkus.store;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.langchain4j.data.message.ChatMessageType;

/**
 * Reconciles a stored working-memory sequence against an incoming list written through
 * {@code updateMessages} so rewrites (window eviction or retention trims) keep the original
 * {@code createdAt} on surviving entries and return evicted entries for archiving instead of
 * losing them from the daily journal slice.
 */
public final class WorkingMemoryReconciler {

    private static final int NEW = -1;
    private static final String SYSTEM_TYPE = "\"type\":\"" + ChatMessageType.SYSTEM + "\"";

    /** One stored message paired with its original creation timestamp. */
    public record Entry(Instant createdAt, String json) {
    }

    /**
     * One message in the reconciled incoming list. {@code existingIndex} is {@code -1} when the
     * message is newly added at this call (with {@code createdAt} equal to {@code now}) or is the system
     * prompt that takes the place of the stored one, whose {@code createdAt} it keeps.
     */
    public record Kept(int incomingIndex, int existingIndex, Instant createdAt, String json) {
    }

    /**
     * Reconciliation outcome: {@code evicted} lists the dropped stored entries in original order, without a
     * system prompt that was replaced by another one, which says nothing about the day;
     * {@code kept} matches the incoming list; {@code appendedIncomingIndices} lists the indices of
     * newly added incoming messages; {@code survivingInOrderWithoutPrecedingNew} is true when every
     * surviving row stays in its original relative order with new messages only at the tail;
     * {@code promptReplaced} is true when the leading system prompt took the place of the stored one.
     */
    public record Reconciled(
            List<Entry> evicted,
            List<Kept> kept,
            List<Integer> appendedIncomingIndices,
            boolean appendOnly,
            boolean survivingInOrderWithoutPrecedingNew,
            boolean promptReplaced) {
    }

    private WorkingMemoryReconciler() {
    }

    /** Reconciles {@code existing} against {@code incomingJson}, stamping new entries with {@code now}. */
    public static Reconciled reconcile(List<Entry> existing, List<String> incomingJson, Instant now) {
        if (isAppendOf(existing, incomingJson)) {
            List<Kept> kept = new ArrayList<>(incomingJson.size());
            List<Integer> appended = new ArrayList<>(incomingJson.size() - existing.size());
            for (int i = 0; i < existing.size(); i++) {
                Entry entry = existing.get(i);
                kept.add(new Kept(i, i, entry.createdAt(), incomingJson.get(i)));
            }
            for (int i = existing.size(); i < incomingJson.size(); i++) {
                kept.add(new Kept(i, -1, now, incomingJson.get(i)));
                appended.add(i);
            }
            return new Reconciled(List.of(), kept, appended, true, true, false);
        }

        int existingCount = existing.size();
        int incomingCount = incomingJson.size();
        boolean promptReplaced = existingCount > 0 && incomingCount > 0
                && isSystem(existing.getFirst().json()) && isSystem(incomingJson.getFirst())
                && !existing.getFirst().json().equals(incomingJson.getFirst());
        boolean headKept = !promptReplaced && keepsHead(existing, incomingJson);
        int offset = promptReplaced || headKept ? 1 : 0;

        int[] matched = align(existing, offset, incomingJson, offset);
        if (headKept) {
            matched[0] = 0;
        }

        Set<Integer> matchedExistingIndices = new HashSet<>();
        for (int index : matched) {
            matchedExistingIndices.add(index);
        }
        List<Entry> evicted = new ArrayList<>();
        for (int i = promptReplaced ? 1 : 0; i < existingCount; i++) {
            if (!matchedExistingIndices.contains(i)) {
                evicted.add(existing.get(i));
            }
        }

        List<Kept> kept = new ArrayList<>(incomingCount);
        List<Integer> appended = new ArrayList<>();
        boolean sawNew = false;
        boolean inOrderNoPrecedingNew = !promptReplaced;
        int previousExisting = -1;
        for (int i = 0; i < incomingCount; i++) {
            int existingIndex = matched[i];
            boolean replacement = i == 0 && promptReplaced;
            if (existingIndex == NEW) {
                sawNew = true;
                if (!replacement) {
                    appended.add(i);
                }
            } else {
                if (sawNew || existingIndex <= previousExisting) {
                    inOrderNoPrecedingNew = false;
                }
                previousExisting = existingIndex;
            }
            Instant createdAt = replacement ? existing.getFirst().createdAt()
                    : existingIndex == NEW ? now : existing.get(existingIndex).createdAt();
            kept.add(new Kept(i, existingIndex, createdAt, incomingJson.get(i)));
        }
        return new Reconciled(evicted, kept, appended, false, inOrderNoPrecedingNew, promptReplaced);
    }

    /** The first message stays put unless dropping it explains the rest of the list better. */
    private static boolean keepsHead(List<Entry> existing, List<String> incoming) {
        return !existing.isEmpty() && !incoming.isEmpty() && existing.getFirst().json().equals(incoming.getFirst())
                && (longestSuffixPrefixOverlap(existing, 1, existing.size(), incoming, 1, incoming.size()) > 0
                        || longestSuffixPrefixOverlap(existing, 0, existing.size(), incoming, 0, incoming.size()) == 0);
    }

    /** The text of a message cannot match, because its quotes are escaped in the JSON. */
    private static boolean isSystem(String json) {
        return json.contains(SYSTEM_TYPE);
    }

    /**
     * Pairs every incoming message with the stored one it is, or {@link #NEW}. Two readings are tried and the one that
     * recognizes more messages wins: by runs, which holds when the same message occurs many times, and from the end, which
     * holds when the last stored message is gone.
     */
    private static int[] align(List<Entry> existing, int existingStart, List<String> incoming, int incomingStart) {
        int[] byRuns = alignByRuns(existing, existingStart, incoming, incomingStart);
        int[] fromTheEnd = alignFromTheEnd(existing, existingStart, incoming, incomingStart);
        return recognized(byRuns) >= recognized(fromTheEnd) ? byRuns : fromTheEnd;
    }

    private static long recognized(int[] matched) {
        return Arrays.stream(matched).filter(index -> index != NEW).count();
    }

    /**
     * The last stored message is known to be the last one before whatever is new, so the longest run of equal messages that
     * ends with it is taken first, then the same is done for what precedes that run.
     */
    private static int[] alignByRuns(List<Entry> existing, int existingStart, List<String> incoming, int incomingStart) {
        int[] matched = new int[incoming.size()];
        Arrays.fill(matched, NEW);
        int existingEnd = existing.size();
        int incomingEnd = incoming.size();
        while (existingEnd > existingStart && incomingEnd > incomingStart) {
            int length = 0;
            int end = incomingEnd;
            for (int candidate = incomingStart + 1; candidate <= incomingEnd; candidate++) {
                int run = runEndingAt(existing, existingStart, existingEnd, incoming, incomingStart, candidate);
                if (run > length) {
                    length = run;
                    end = candidate;
                }
            }
            for (int i = 1; i <= length; i++) {
                matched[end - i] = existingEnd - i;
            }
            existingEnd -= Math.max(length, 1);
            incomingEnd = end - length;
        }
        return matched;
    }

    private static int runEndingAt(List<Entry> existing, int existingStart, int existingEnd, List<String> incoming,
            int incomingStart, int incomingEnd) {
        int limit = Math.min(existingEnd - existingStart, incomingEnd - incomingStart);
        int length = 0;
        while (length < limit
                && existing.get(existingEnd - length - 1).json().equals(incoming.get(incomingEnd - length - 1))) {
            length++;
        }
        return length;
    }

    private static boolean isAppendOf(List<Entry> existing, List<String> incoming) {
        if (incoming.size() < existing.size()) {
            return false;
        }
        for (int i = 0; i < existing.size(); i++) {
            if (!existing.get(i).json().equals(incoming.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static int longestSuffixPrefixOverlap(
            List<Entry> existing,
            int existingStart,
            int existingEnd,
            List<String> incoming,
            int incomingStart,
            int incomingEnd) {
        int max = Math.min(existingEnd - existingStart, incomingEnd - incomingStart);
        for (int k = max; k >= 1; k--) {
            int eStart = existingEnd - k;
            boolean matches = true;
            for (int j = 0; j < k; j++) {
                if (!existing.get(eStart + j).json().equals(incoming.get(incomingStart + j))) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                return k;
            }
        }
        return 0;
    }

    private static int[] alignFromTheEnd(List<Entry> existing, int existingStart, List<String> incoming,
            int incomingStart) {
        int[] matched = new int[incoming.size()];
        Arrays.fill(matched, NEW);
        Map<String, Deque<Integer>> positions = new HashMap<>();
        for (int i = existingStart; i < existing.size(); i++) {
            positions.computeIfAbsent(existing.get(i).json(), ignored -> new ArrayDeque<>()).addLast(i);
        }
        int limit = existing.size();
        for (int i = incoming.size() - 1; i >= incomingStart; i--) {
            Deque<Integer> candidates = positions.getOrDefault(incoming.get(i), new ArrayDeque<>());
            while (!candidates.isEmpty() && candidates.peekLast() >= limit) {
                candidates.removeLast();
            }
            if (!candidates.isEmpty()) {
                limit = candidates.removeLast();
                matched[i] = limit;
            }
        }
        return matched;
    }
}
