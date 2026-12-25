package dev.omatheusmesmo.qlawkus.store.pg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.Instant;
import java.util.List;

import javax.sql.DataSource;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.ledger.DurableTaskState;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class HybridDurableTaskStateStoreTest {

    private static final String SESSION = "task-2b9f4d10";
    private static final Instant AT = Instant.parse("2026-12-13T12:00:00Z");

    @Inject
    HybridDurableTaskStateStore store;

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
    void aSavedStateIsReadBackFromFilesAndDatabaseAndForgetClearsBoth() {
        DurableTaskState state = new DurableTaskState(List.of("https://github.com/acme/app/pull/5"), null, null, AT);

        store.save(SESSION, state);

        assertEquals(state, store.find(SESSION).orElseThrow());
        store.forget(SESSION);
        assertFalse(store.find(SESSION).isPresent());
    }
}
