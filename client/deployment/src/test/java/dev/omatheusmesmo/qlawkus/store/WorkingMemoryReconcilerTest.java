package dev.omatheusmesmo.qlawkus.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.store.WorkingMemoryReconciler.Entry;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryReconciler.Reconciled;

class WorkingMemoryReconcilerTest {

    private static final Instant T1 = Instant.parse("2026-12-12T10:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-12T11:00:00Z");
    private static final Instant T3 = Instant.parse("2026-12-13T09:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");

    @Test
    void pureAppendKeepsExistingAndStampsOnlyTail() {
        List<Entry> existing = List.of(new Entry(T1, "u1"), new Entry(T2, "a1"));

        Reconciled result = WorkingMemoryReconciler.reconcile(existing, List.of("u1", "a1", "u2"), NOW);

        assertTrue(result.appendOnly());
        assertTrue(result.survivingInOrderWithoutPrecedingNew());
        assertTrue(result.evicted().isEmpty());
        assertEquals(List.of(2), result.appendedIncomingIndices());
        assertEquals(T1, result.kept().get(0).createdAt());
        assertEquals(T2, result.kept().get(1).createdAt());
        assertEquals(NOW, result.kept().get(2).createdAt());
    }

    @Test
    void prefixEvictionWithDuplicatesPreservesLatestSurvivingTimestamps() {
        List<Entry> existing = List.of(
                new Entry(T1, "ok"),
                new Entry(T2, "middle"),
                new Entry(T3, "ok"));

        Reconciled result = WorkingMemoryReconciler.reconcile(existing, List.of("ok", "new"), NOW);

        assertFalse(result.appendOnly());
        assertTrue(result.survivingInOrderWithoutPrecedingNew());
        assertEquals(List.of(new Entry(T1, "ok"), new Entry(T2, "middle")), result.evicted());
        assertEquals(2, result.kept().size());
        assertEquals(2, result.kept().get(0).existingIndex());
        assertEquals(T3, result.kept().get(0).createdAt());
        assertEquals(-1, result.kept().get(1).existingIndex());
        assertEquals(NOW, result.kept().get(1).createdAt());
        assertEquals(List.of(1), result.appendedIncomingIndices());
    }

    @Test
    void pinnedLeadingSystemMessageStaysAnchoredAcrossEviction() {
        List<Entry> existing = List.of(
                new Entry(T1, "system"),
                new Entry(T1, "u1"),
                new Entry(T2, "a1"),
                new Entry(T3, "u2"));

        Reconciled result = WorkingMemoryReconciler.reconcile(existing, List.of("system", "u2", "a2"), NOW);

        assertFalse(result.appendOnly());
        assertTrue(result.survivingInOrderWithoutPrecedingNew());
        assertEquals(List.of(new Entry(T1, "u1"), new Entry(T2, "a1")), result.evicted());
        assertEquals(List.of(2), result.appendedIncomingIndices());
        assertEquals(T1, result.kept().get(0).createdAt());
        assertEquals(T3, result.kept().get(1).createdAt());
        assertEquals(NOW, result.kept().get(2).createdAt());
    }

    @Test
    void replacedPrefixStillPreservesSurvivingTailTimestampsAndFlagsPrecedingNew() {
        List<Entry> existing = List.of(new Entry(T1, "old"), new Entry(T2, "kept"));

        Reconciled result = WorkingMemoryReconciler.reconcile(existing, List.of("changed", "kept"), NOW);

        assertFalse(result.appendOnly());
        assertFalse(result.survivingInOrderWithoutPrecedingNew());
        assertEquals(List.of(new Entry(T1, "old")), result.evicted());
        assertEquals(List.of(0), result.appendedIncomingIndices());
        assertEquals(NOW, result.kept().get(0).createdAt());
        assertEquals(T2, result.kept().get(1).createdAt());
    }

    private static String prompt(String text) {
        return "{\"text\":\"" + text + "\",\"type\":\"SYSTEM\"}";
    }

    @Test
    void aChangedSystemPromptAndARepeatedMessageLeaveTheRestInPlace() {
        List<Entry> existing = List.of(
                new Entry(T1, prompt("at ten")),
                new Entry(T1, "ok"),
                new Entry(T1, "a1"),
                new Entry(T2, "u2"),
                new Entry(T2, "a2"));

        Reconciled result = WorkingMemoryReconciler.reconcile(existing,
                List.of(prompt("at noon"), "ok", "a1", "u2", "a2", "ok", "a3"), NOW);

        assertTrue(result.evicted().isEmpty(), "nothing left the conversation: " + result.evicted());
        assertEquals(List.of(5, 6), result.appendedIncomingIndices());
        assertEquals(List.of(T1, T1, T1, T2, T2, NOW, NOW), createdAt(result));
        assertEquals(prompt("at noon"), result.kept().getFirst().json());
        assertFalse(result.survivingInOrderWithoutPrecedingNew(), "the stored prompt has to be rewritten");
    }

    @Test
    void trimmingTheOldestTurnEvictsOnlyThatTurnWhenEveryTurnCallsTheSameTool() {
        List<Entry> existing = List.of(
                new Entry(T1, prompt("at ten")),
                new Entry(T1, "u1"), new Entry(T1, "call"), new Entry(T1, "result"), new Entry(T1, "a1"),
                new Entry(T2, "u2"), new Entry(T2, "call"), new Entry(T2, "result"), new Entry(T2, "a2"));

        Reconciled result = WorkingMemoryReconciler.reconcile(existing,
                List.of(prompt("at noon"), "u2", "call", "result", "a2", "u3", "call", "result", "a3"), NOW);

        assertEquals(existing.subList(1, 5), result.evicted());
        assertEquals(List.of(5, 6, 7, 8), result.appendedIncomingIndices());
        assertEquals(List.of(T1, T2, T2, T2, T2, NOW, NOW, NOW, NOW), createdAt(result));
    }

    @Test
    void aMessageRewrittenInTheMiddleDoesNotDisturbItsNeighbours() {
        List<Entry> existing = List.of(
                new Entry(T1, "ok"), new Entry(T1, "long result"), new Entry(T2, "ok"), new Entry(T3, "a2"));

        Reconciled result = WorkingMemoryReconciler.reconcile(existing,
                List.of("ok", "short result", "ok", "a2", "ok"), NOW);

        assertEquals(List.of(new Entry(T1, "long result")), result.evicted());
        assertEquals(List.of(1, 4), result.appendedIncomingIndices());
        assertEquals(List.of(T1, NOW, T2, T3, NOW), createdAt(result));
    }

    @Test
    void aRemovedLastMessageDoesNotTakeAnEarlierCopyWithIt() {
        List<Entry> existing = List.of(
                new Entry(T1, "u1"), new Entry(T1, "ok"), new Entry(T2, "a1"), new Entry(T3, "ok"));

        Reconciled result = WorkingMemoryReconciler.reconcile(existing, List.of("u1", "ok", "a1"), NOW);

        assertEquals(List.of(new Entry(T3, "ok")), result.evicted());
        assertTrue(result.appendedIncomingIndices().isEmpty());
        assertEquals(List.of(T1, T1, T2), createdAt(result));
    }

    @Test
    void aReplacedPromptIsRewrittenEvenWhenNothingElseSurvives() {
        Reconciled result = WorkingMemoryReconciler.reconcile(List.of(new Entry(T1, prompt("at ten"))),
                List.of(prompt("at noon"), "u1"), NOW);

        assertTrue(result.promptReplaced());
        assertFalse(result.survivingInOrderWithoutPrecedingNew(), "appending alone would lose the new prompt");
        assertEquals(List.of(1), result.appendedIncomingIndices());
        assertEquals(List.of(T1, NOW), createdAt(result));
    }

    private static List<Instant> createdAt(Reconciled result) {
        return result.kept().stream().map(WorkingMemoryReconciler.Kept::createdAt).toList();
    }
}
