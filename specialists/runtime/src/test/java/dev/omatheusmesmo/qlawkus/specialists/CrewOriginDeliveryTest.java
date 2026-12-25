package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;

class CrewOriginDeliveryTest {

    @TempDir
    Path state;

    @Test
    void aCrewWithoutAChatAppendsItsReplyToTheOriginConversation() {
        RecordingWorkingMemoryStore memory = new RecordingWorkingMemoryStore();
        CrewOriginDelivery delivery = new CrewOriginDelivery(memory);
        List<WorkflowResultReadyEvent> replies = new ArrayList<>();
        CrewWorkerTurn turn = (conversation, prompt, origin) -> "done";
        CrewSynthesisTurn synthesis = prompt -> "Summary from the crew.";
        CrewService service = new CrewService(
                CrewFixtures.settings(true, 4, 2, Duration.ofMinutes(1), 4000, 20, SpecialistsConfig.OnFinish.REPLY),
                new CrewStore(state.resolve("crews")), null, turn, synthesis, EXECUTOR, card -> {
                }, live -> {
                },
                replies::add,
                text -> text, Clock.systemUTC(), 0, Executors.newSingleThreadScheduledExecutor(), AgentMeters.disabled(),
                List.of(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK), CrewTracing.disabled(),
                delivery);
        CrewOrigin origin = new CrewOrigin(ConversationId.SHARED, null, null);
        service.start("release check", List.of(new CrewTask("a", "brief for a")), origin, "Check release.");
        CrewFixtures.await(() -> memory.getMessages(ConversationId.SHARED).size() == 1);

        assertTrue(replies.isEmpty());
        assertTrue(memory.getMessages(ConversationId.SHARED).get(0) instanceof AiMessage ai
                && ai.text().contains("Summary from the crew."));
    }

    @Test
    void aFailedAppendLeavesItsCrewPendingAndAllowsTheNextNotice() {
        CrewStore store = new CrewStore(state.resolve("crews"));
        CrewWorker worker = CrewWorker.queued("check", "Check release", CrewGrant.READ_ONLY,
                SpecialistsConfig.Tier.DEFAULT, List.of(), false, Instant.EPOCH)
                .finished(WorkerState.CANCELLED, Instant.EPOCH.plusSeconds(2), null, null);
        // Recovery visits the newest board first.
        Crew first = new Crew("0123456789abcdef", "first", "owner", Instant.EPOCH.plusSeconds(1),
                new CrewOrigin("unavailable", null, null), false, List.of(worker), 0, null, null);
        Crew next = new Crew("0123456789abcdee", "next", "owner", Instant.EPOCH,
                new CrewOrigin(ConversationId.SHARED, null, null), false, List.of(worker), 0, null, null);
        store.save(first);
        store.save(next);
        RecordingWorkingMemoryStore memory = new RecordingWorkingMemoryStore();
        memory.failingConversation = first.origin().memoryId();
        CrewService service = new CrewService(
                CrewFixtures.settings(true, 4, 2, Duration.ofMinutes(1), 4000, 20, SpecialistsConfig.OnFinish.NOTICE),
                store, null, (conversation, prompt, origin) -> "done", prompt -> "summary", EXECUTOR,
                card -> {
                }, live -> {
                }, reply -> {
                }, text -> text, Clock.systemUTC(), 0,
                Executors.newSingleThreadScheduledExecutor(), AgentMeters.disabled(),
                List.of(SpecialistsConfig.Tier.DEFAULT), CrewTracing.disabled(), new CrewOriginDelivery(memory));

        service.recover();

        assertFalse(store.find(first.id()).orElseThrow().notified());
        assertTrue(store.find(next.id()).orElseThrow().notified());
        assertEquals(1, memory.getMessages(ConversationId.SHARED).size());
        memory.failingConversation = null;
        service.recover();
        assertTrue(store.find(first.id()).orElseThrow().notified());
        assertEquals(1, memory.getMessages(first.origin().memoryId()).size());
        assertEquals(1, memory.getMessages(ConversationId.SHARED).size());
    }

    private static final ExecutorService EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    private static final class RecordingWorkingMemoryStore implements WorkingMemoryStore {
        private String failingConversation;
        private final Map<String, List<ChatMessage>> messages = new HashMap<>();

        @Override
        public List<ChatMessage> getMessages(String memoryId) {
            return new ArrayList<>(messages.getOrDefault(memoryId, List.of()));
        }

        @Override
        public void updateMessages(String memoryId, List<ChatMessage> updated) {
            messages.put(memoryId, new ArrayList<>(updated));
        }

        @Override
        public void appendMessages(String memoryId, List<ChatMessage> appended, boolean completesTurn) {
            if (memoryId.equals(failingConversation)) {
                throw new IllegalStateException("Conversation unavailable");
            }
            List<ChatMessage> combined = new ArrayList<>(getMessages(memoryId));
            combined.addAll(appended);
            messages.put(memoryId, combined);
        }

        @Override
        public void deleteMessages(String memoryId) {
            messages.remove(memoryId);
        }

        @Override
        public void archiveMessages(String memoryId) {
            messages.remove(memoryId);
        }

        @Override
        public Instant lastActivity(String memoryId) {
            return null;
        }

        @Override
        public List<ChatMessage> findByDateRange(LocalDate date) {
            return List.of();
        }

        @Override
        public long count() {
            return 0;
        }

        @Override
        public void purgeAll() {
            messages.clear();
        }

        @Override
        public void verifyWritable() {
        }
    }
}
