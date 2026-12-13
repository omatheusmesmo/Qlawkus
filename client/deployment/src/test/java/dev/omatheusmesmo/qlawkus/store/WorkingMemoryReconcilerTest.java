package dev.omatheusmesmo.qlawkus.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.omatheusmesmo.qlawkus.store.WorkingMemoryReconciler.Entry;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryReconciler.Reconciled;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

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
}
