package dev.omatheusmesmo.qlawkus.store.pg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.List;

import javax.sql.DataSource;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.ledger.DurableTaskState;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskCheckpoint;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedger;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class PgDurableTaskStateStoreTest {

    private static final String SESSION = "task-7c1d0e3a";
    private static final Instant FIRST = Instant.parse("2026-12-13T12:00:00Z");
    private static final Instant LATER = Instant.parse("2026-12-13T12:05:00Z");

    @Inject
    PgDurableTaskStateStore store;

    @Inject
    DataSource dataSource;

    @BeforeEach
    @AfterEach
    void emptyTable() throws Exception {
        try (var connection = dataSource.getConnection();
                var statement = connection.prepareStatement("DELETE FROM session_task_state")) {
            statement.executeUpdate();
        }
    }

    @Test
    void aStateWithItemsVerificationAndCheckpointReadsBackEqualFromTheDatabase() {
        DurableTaskState state = new DurableTaskState(
                List.of("https://github.com/acme/app/pull/42"),
                new TaskLedger.Verification("mvn", false, "[ERROR] ReminderTest failed", 25),
                new TaskCheckpoint(25, "Fix the reminder", "- edited src/Reminder.java (step 3)",
                        "`mvn` failed at step 25", "Re-run the build", "- src/Reminder.java"),
                LATER);

        store.save(SESSION, state);

        assertEquals(state, store.find(SESSION).orElseThrow());
    }

    @Test
    void twoWritersKeepEveryCreatedItemAndForgetRemovesTheRow() {
        store.save(SESSION, new DurableTaskState(List.of("https://github.com/acme/app/pull/2"), null, null, LATER));
        store.save(SESSION, new DurableTaskState(List.of("https://github.com/acme/app/pull/1"), null, null, FIRST));

        assertEquals(List.of("https://github.com/acme/app/pull/2", "https://github.com/acme/app/pull/1"),
                store.find(SESSION).orElseThrow().created());

        store.forget(SESSION);

        assertFalse(store.find(SESSION).isPresent());
    }

    @Test
    void anUnstorableIdIsNeverFoundAndNeverWritten() {
        assertFalse(store.find("../escape").isPresent());
        assertThrows(IllegalArgumentException.class,
                () -> store.save("../escape", new DurableTaskState(List.of(), null, null, FIRST)));
    }
}
