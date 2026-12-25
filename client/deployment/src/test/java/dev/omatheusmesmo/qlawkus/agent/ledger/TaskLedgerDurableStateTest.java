package dev.omatheusmesmo.qlawkus.agent.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.omatheusmesmo.qlawkus.dto.CommandResult;
import dev.omatheusmesmo.qlawkus.store.DurableTaskStateStore;
import dev.omatheusmesmo.qlawkus.tool.shell.TestRedactors;

class TaskLedgerDurableStateTest {

    private static final String SESSION = "qlawkus-shared";
    private static final String GENUINE_URL = "https://github.com/acme/app/pull/42";

    private final InMemoryDurableStore store = new InMemoryDurableStore();

    @Test
    void createdItemsAndTheLatestCheckpointSurviveARestart() {
        TaskLedgers before = ledgers();
        before.recordCreated(SESSION, GENUINE_URL);
        recordRoundsEndingInAFailingBuild(before);

        TaskLedgers after = ledgers();

        assertEquals(List.of(GENUINE_URL), after.snapshot(SESSION).orElseThrow().created());
        TaskCheckpoint checkpoint = after.latestCheckpoint(SESSION).orElseThrow();
        assertEquals(25, checkpoint.round());
        assertTrue(checkpoint.blockedBy().contains("failed"));
        assertTrue(after.render(SESSION, List.of()).orElseThrow().contains(GENUINE_URL));
    }

    @Test
    void aResetKeepsTheCreatedItemsAndTheCheckpointAndDropsFilesAndCommands() {
        TaskLedgers ledgers = ledgers();
        ledgers.recordCreated(SESSION, GENUINE_URL);
        recordRoundsEndingInAFailingBuild(ledgers);

        ledgers.reset(SESSION);

        TaskLedger.Snapshot kept = ledgers.snapshot(SESSION).orElseThrow();
        assertEquals(List.of(GENUINE_URL), kept.created());
        assertTrue(kept.filesRead().isEmpty());
        assertTrue(kept.filesEdited().isEmpty());
        assertTrue(kept.commands().isEmpty());
        assertTrue(kept.lastVerification().isEmpty());
        assertTrue(ledgers.latestCheckpoint(SESSION).isPresent());
        assertEquals(List.of(GENUINE_URL), ledgers().snapshot(SESSION).orElseThrow().created());
    }

    @Test
    void closingTheSessionForgetsWhatWasKept() {
        TaskLedgers ledgers = ledgers();
        ledgers.recordCreated(SESSION, GENUINE_URL);

        ledgers.clear(SESSION);

        assertTrue(store.find(SESSION).isEmpty());
        assertTrue(ledgers().snapshot(SESSION).isEmpty());
    }

    @Test
    void aConversationWithNoStoredStateStartsEmpty() {
        assertTrue(ledgers().snapshot(SESSION).isEmpty());
        assertFalse(ledgers().latestCheckpoint(SESSION).isPresent());
    }

    @Test
    void aFailingStoreNeverStopsTheTurnAndTheItemStaysInMemory() {
        TaskLedgers ledgers = new TaskLedgers(TaskLedgers.Settings.defaults(), TestRedactors.withNoConfiguredSecrets(),
                new FailingStore());

        ledgers.recordCreated(SESSION, GENUINE_URL);

        assertEquals(List.of(GENUINE_URL), ledgers.snapshot(SESSION).orElseThrow().created());
    }

    private TaskLedgers ledgers() {
        return new TaskLedgers(TaskLedgers.Settings.defaults(), TestRedactors.withNoConfiguredSecrets(), store);
    }

    private static void recordRoundsEndingInAFailingBuild(TaskLedgers ledgers) {
        for (int round = 1; round <= 24; round++) {
            ledgers.record(SESSION, read("src/File" + round + ".java"), "class File" + round + " {}", false);
        }
        ledgers.record(SESSION, shell("mvn test -pl core"),
                new CommandResult("[ERROR] ReminderTest.firesOnce failed\n", "", 1, 10, false).toString(), false);
    }

    private static ToolExecutionRequest read(String path) {
        return ToolExecutionRequest.builder().name("readFile").arguments("{\"path\":\"" + path + "\"}").build();
    }

    private static ToolExecutionRequest shell(String command) {
        return ToolExecutionRequest.builder().name("runCommand").arguments("{\"command\":\"" + command + "\"}")
                .build();
    }

    static final class InMemoryDurableStore implements DurableTaskStateStore {

        private final Map<String, DurableTaskState> states = new HashMap<>();

        @Override
        public Optional<DurableTaskState> find(String sessionId) {
            return Optional.ofNullable(states.get(sessionId));
        }

        @Override
        public void save(String sessionId, DurableTaskState state) {
            states.put(sessionId, state);
        }

        @Override
        public void forget(String sessionId) {
            states.remove(sessionId);
        }

        @Override
        public void verifyWritable() {
        }
    }

    private static final class FailingStore implements DurableTaskStateStore {

        @Override
        public Optional<DurableTaskState> find(String sessionId) {
            return Optional.empty();
        }

        @Override
        public void save(String sessionId, DurableTaskState state) {
            throw new IllegalStateException("disk full");
        }

        @Override
        public void forget(String sessionId) {
        }

        @Override
        public void verifyWritable() {
        }
    }
}
