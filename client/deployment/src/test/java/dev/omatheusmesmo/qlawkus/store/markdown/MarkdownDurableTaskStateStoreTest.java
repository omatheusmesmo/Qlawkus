package dev.omatheusmesmo.qlawkus.store.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.agent.ledger.DurableTaskState;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedger;

class MarkdownDurableTaskStateStoreTest {

    private static final String SESSION = "task-0f8e2a6c";
    private static final Instant FIRST = Instant.parse("2026-12-13T12:00:00Z");
    private static final Instant LATER = Instant.parse("2026-12-13T12:05:00Z");

    @TempDir
    Path directory;

    @Test
    void anOlderCopyAddsItsItemsButNeverReplacesTheNewerVerification() {
        MarkdownDurableTaskStateStore store = store();
        store.save(SESSION, new DurableTaskState(List.of("https://github.com/acme/app/pull/2"),
                new TaskLedger.Verification("mvn", true, "", 9), null, LATER));

        store.save(SESSION, new DurableTaskState(List.of("https://github.com/acme/app/pull/1"),
                new TaskLedger.Verification("mvn", false, "old", 3), null, FIRST));

        DurableTaskState found = store.find(SESSION).orElseThrow();
        assertEquals(List.of("https://github.com/acme/app/pull/2", "https://github.com/acme/app/pull/1"),
                found.created());
        assertEquals(new TaskLedger.Verification("mvn", true, "", 9), found.lastVerification());
    }

    @Test
    void twoWritersOfOneSessionNeverLoseEachOthersCreatedItems() {
        MarkdownDurableTaskStateStore store = store();
        store.save(SESSION, state(List.of("https://github.com/acme/app/pull/1"), FIRST));
        store.save(SESSION, state(List.of("https://github.com/acme/app/pull/2"), LATER));
        store.save(SESSION, state(List.of("https://github.com/acme/app/pull/3"), LATER.plusSeconds(1)));

        assertEquals(List.of("https://github.com/acme/app/pull/1", "https://github.com/acme/app/pull/2",
                "https://github.com/acme/app/pull/3"), store.find(SESSION).orElseThrow().created());
    }

    @Test
    void forgettingAStateRemovesItOnlyForThatSession() {
        MarkdownDurableTaskStateStore store = store();
        store.save(SESSION, state(List.of("https://github.com/acme/app/pull/3"), FIRST));
        store.save("qlawkus-shared", state(List.of(), FIRST));

        store.forget(SESSION);

        assertFalse(store.find(SESSION).isPresent());
        assertTrue(store.find("qlawkus-shared").isPresent());
    }

    @Test
    void anUnstorableIdIsNeverFoundAndNeverWritten() {
        MarkdownDurableTaskStateStore store = store();

        assertFalse(store.find("../escape").isPresent());
        assertThrows(IllegalArgumentException.class, () -> store.save("../escape", state(List.of(), FIRST)));
    }

    @Test
    void anUnreadableFileIsSkippedInsteadOfFailingTheTurn() throws Exception {
        MarkdownDurableTaskStateStore store = store();
        Files.createDirectories(directory);
        Files.writeString(directory.resolve(SESSION + ".json"), "{not json", StandardCharsets.UTF_8);

        assertFalse(store.find(SESSION).isPresent());
    }

    private MarkdownDurableTaskStateStore store() {
        return new MarkdownDurableTaskStateStore(directory);
    }

    private static DurableTaskState state(List<String> created, Instant updatedAt) {
        return new DurableTaskState(created, null, null, updatedAt);
    }
}
