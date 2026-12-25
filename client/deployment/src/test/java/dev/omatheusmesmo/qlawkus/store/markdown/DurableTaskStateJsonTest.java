package dev.omatheusmesmo.qlawkus.store.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.ledger.DurableTaskState;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskCheckpoint;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedger;

class DurableTaskStateJsonTest {

    private static final Instant UPDATED = Instant.parse("2026-12-13T12:00:00.123456Z");

    @Test
    void aStateWithItemsAVerificationAndACheckpointReadsBackEqual() {
        DurableTaskState state = new DurableTaskState(
                List.of("https://github.com/acme/app/pull/42", "https://github.com/acme/app/issues/7"),
                new TaskLedger.Verification("mvn", false, "[ERROR] ReminderTest failed", 25),
                new TaskCheckpoint(25, "Fix the reminder", "- edited src/Reminder.java (step 3)",
                        "`mvn` failed at step 25", "Re-run the build", "- src/Reminder.java"),
                UPDATED);

        assertEquals(state, DurableTaskStateJson.read(DurableTaskStateJson.write(state)));
    }

    @Test
    void aRecordWithoutTheOptionalPartsReadsAsAnEmptyState() {
        DurableTaskState state = DurableTaskStateJson.read("{\"updatedAt\":\"2026-12-13T12:00:00.123456Z\"}");

        assertEquals(List.of(), state.created());
        assertNull(state.lastVerification());
        assertNull(state.checkpoint());
        assertEquals(UPDATED, state.updatedAt());
    }

    @Test
    void unknownFieldsAreIgnoredAndAFileWithoutATimestampIsRefused() {
        DurableTaskState state = DurableTaskStateJson
                .read("{\"created\":[\"https://github.com/acme/app/pull/1\"],\"future\":true,"
                        + "\"updatedAt\":\"2026-12-13T12:00:00Z\"}");

        assertEquals(List.of("https://github.com/acme/app/pull/1"), state.created());
        assertFalse(state.created().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> DurableTaskStateJson.read("{\"created\":[]}"));
    }
}
