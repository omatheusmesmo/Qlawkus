package dev.omatheusmesmo.qlawkus.store;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reconciles a stored working-memory sequence against an incoming list written through
 * {@code updateMessages} so rewrites (window eviction or retention trims) keep the original
 * {@code createdAt} on surviving entries and return evicted entries for archiving instead of
 * losing them from the daily journal slice.
 */
public final class WorkingMemoryReconciler {

    /** One stored message paired with its original creation timestamp. */
    public record Entry(Instant createdAt, String json) {
    }

    /**
     * One message in the reconciled incoming list. {@code existingIndex} is {@code -1} when the
     * message is newly added at this call (with {@code createdAt} equal to {@code now}).
     */
    public record Kept(int incomingIndex, int existingIndex, Instant createdAt, String json) {
    }

    /**
     * Reconciliation outcome: {@code evicted} lists the dropped stored entries in original order;
     * {@code kept} matches the incoming list; {@code appendedIncomingIndices} lists the indices of
     * newly added incoming messages; {@code survivingInOrderWithoutPrecedingNew} is true when every
     * surviving row stays in its original relative order with new messages only at the tail.
     */
    public record Reconciled(
            List<Entry> evicted,
            List<Kept> kept,
            List<Integer> appendedIncomingIndices,
            boolean appendOnly,
            boolean survivingInOrderWithoutPrecedingNew) {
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
            return new Reconciled(List.of(), kept, appended, true, true);
        }

        int existingCount = existing.size();
        int incomingCount = incomingJson.size();
        Kept[] matched = new Kept[incomingCount];
        Set<Integer> matchedExistingIndices = new HashSet<>();

        int existingOffset = 0;
        int incomingOffset = 0;
        if (existingCount > 0 && incomingCount > 0
                && existing.getFirst().json().equals(incomingJson.getFirst())
                && (longestSuffixPrefixOverlap(existing, 1, existingCount, incomingJson, 1, incomingCount) > 0
                        || longestSuffixPrefixOverlap(existing, 0, existingCount, incomingJson, 0, incomingCount) == 0)) {
            matched[0] = new Kept(0, 0, existing.getFirst().createdAt(), incomingJson.getFirst());
            matchedExistingIndices.add(0);
            existingOffset = 1;
            incomingOffset = 1;
        }

        int tailOverlap = longestSuffixPrefixOverlap(existing, existingOffset, existingCount, incomingJson, incomingOffset,
                incomingCount);
        if (tailOverlap > 0) {
            int existingMatchStart = existingCount - tailOverlap;
            for (int j = 0; j < tailOverlap; j++) {
                int eIdx = existingMatchStart + j;
                int iIdx = incomingOffset + j;
                matched[iIdx] = new Kept(iIdx, eIdx, existing.get(eIdx).createdAt(), incomingJson.get(iIdx));
                matchedExistingIndices.add(eIdx);
            }
        } else {
            matchGeneral(existing, existingOffset, existingCount, incomingJson, incomingOffset, incomingCount,
                    matched, matchedExistingIndices);
        }

        List<Entry> evicted = new ArrayList<>();
        for (int i = 0; i < existingCount; i++) {
            if (!matchedExistingIndices.contains(i)) {
                evicted.add(existing.get(i));
            }
        }

        List<Kept> kept = new ArrayList<>(incomingCount);
        List<Integer> appended = new ArrayList<>();
        boolean sawNew = false;
        boolean inOrderNoPrecedingNew = true;
        int previousExisting = -1;
        for (int i = 0; i < incomingCount; i++) {
            Kept k = matched[i];
            if (k == null) {
                k = new Kept(i, -1, now, incomingJson.get(i));
                appended.add(i);
                sawNew = true;
            } else {
                if (sawNew || k.existingIndex() <= previousExisting) {
                    inOrderNoPrecedingNew = false;
                }
                previousExisting = k.existingIndex();
            }
            kept.add(k);
        }
        return new Reconciled(evicted, kept, appended, false, inOrderNoPrecedingNew);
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

    private static void matchGeneral(
            List<Entry> existing,
            int existingStart,
            int existingEnd,
            List<String> incoming,
            int incomingStart,
            int incomingEnd,
            Kept[] matched,
            Set<Integer> matchedExistingIndices) {
        Map<String, Deque<Integer>> positions = new HashMap<>();
        for (int i = existingStart; i < existingEnd; i++) {
            positions.computeIfAbsent(existing.get(i).json(), ignored -> new ArrayDeque<>()).addLast(i);
        }
        int limit = existingEnd;
        for (int i = incomingEnd - 1; i >= incomingStart; i--) {
            String json = incoming.get(i);
            Deque<Integer> candidates = positions.get(json);
            if (candidates == null) {
                continue;
            }
            while (!candidates.isEmpty() && candidates.peekLast() >= limit) {
                candidates.removeLast();
            }
            if (!candidates.isEmpty()) {
                int eIdx = candidates.removeLast();
                limit = eIdx;
                matched[i] = new Kept(i, eIdx, existing.get(eIdx).createdAt(), json);
                matchedExistingIndices.add(eIdx);
            }
        }
    }
}
