package dev.omatheusmesmo.qlawkus.agent.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class DurableTaskStateMergeTest {

    private static final Instant FIRST = Instant.parse("2026-12-13T12:00:00Z");
    private static final Instant LATER = Instant.parse("2026-12-13T12:05:00Z");
    private static final TaskLedger.Verification NEWER = new TaskLedger.Verification("mvn", true, "", 9);
    private static final TaskLedger.Verification OLDER = new TaskLedger.Verification("mvn", false, "old", 3);

    @Test
    void theCreatedItemsOfBothCopiesAreKeptInOrderWithoutDuplicates() {
        DurableTaskState stored = new DurableTaskState(List.of("https://github.com/acme/app/pull/1",
                "https://github.com/acme/app/pull/2"), null, null, FIRST);
        DurableTaskState incoming = new DurableTaskState(List.of("https://github.com/acme/app/pull/2",
                "https://github.com/acme/app/pull/3"), null, null, LATER);

        assertEquals(List.of("https://github.com/acme/app/pull/1", "https://github.com/acme/app/pull/2",
                "https://github.com/acme/app/pull/3"), incoming.mergedWith(stored).created());
    }

    @Test
    void theNewerCopyDecidesTheVerificationAndTheCheckpointWhateverTheOrder() {
        DurableTaskState newer = new DurableTaskState(List.of(), NEWER, null, LATER);
        DurableTaskState older = new DurableTaskState(List.of(), OLDER, null, FIRST);

        assertEquals(NEWER, older.mergedWith(newer).lastVerification());
        assertEquals(NEWER, newer.mergedWith(older).lastVerification());
        assertEquals(LATER, older.mergedWith(newer).updatedAt());
    }

    @Test
    void aMissingStoredCopyLeavesTheIncomingStateAsItIs() {
        DurableTaskState incoming = new DurableTaskState(List.of("https://github.com/acme/app/pull/4"), OLDER, null,
                FIRST);

        assertEquals(incoming, incoming.mergedWith(null));
    }

    @Test
    void theCreatedItemsAreBoundedKeepingTheNewest() {
        List<String> many = IntStream.range(0, DurableTaskState.MAX_CREATED + 5)
                .mapToObj(i -> "https://github.com/acme/app/pull/" + i)
                .toList();
        DurableTaskState incoming = new DurableTaskState(many, null, null, LATER);

        List<String> merged = incoming.mergedWith(new DurableTaskState(List.of(), null, null, FIRST)).created();

        assertEquals(DurableTaskState.MAX_CREATED, merged.size());
        assertEquals(many.getLast(), merged.getLast());
    }
}
