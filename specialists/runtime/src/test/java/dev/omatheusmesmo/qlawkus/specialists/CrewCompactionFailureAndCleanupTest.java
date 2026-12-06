package dev.omatheusmesmo.qlawkus.specialists;

import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.await;
import static dev.omatheusmesmo.qlawkus.specialists.CrewFixtures.settings;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkiverse.langchain4j.compaction.CompactionException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CrewCompactionFailureAndCleanupTest {

    private static final CrewOrigin ORIGIN = new CrewOrigin("telegram:42", "telegram", "42");

    @TempDir
    Path state;

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @AfterEach
    void shutdownExecutor() {
        executor.shutdownNow();
    }

    @Test
    void forgetClearsChatMemoryProviderAndWorkingMemoryStoreEvenIfMemoryClearFails() {
        List<String> clearedMemories = new ArrayList<>();
        List<String> deletedConversations = new ArrayList<>();
        WorkingMemoryStore store = recordingStore(deletedConversations);
        ChatMemoryProvider provider = memoryId -> new ChatMemory() {
            @Override
            public Object id() {
                return memoryId;
            }

            @Override
            public void add(ChatMessage message) {
            }

            @Override
            public List<ChatMessage> messages() {
                return List.of();
            }

            @Override
            public void clear() {
                String id = String.valueOf(memoryId);
                if (id.endsWith("-fail")) {
                    throw new IllegalStateException("compaction clear failed");
                }
                clearedMemories.add(id);
            }
        };

        AgentCrewWorkerTurn turn = new AgentCrewWorkerTurn(null, new AgentDeliveryContext(), store, provider);
        turn.forget("qlawkus-crew-cleanup-a");
        turn.forget("qlawkus-crew-cleanup-fail");

        assertEquals(List.of("qlawkus-crew-cleanup-a"), clearedMemories);
        assertEquals(List.of("qlawkus-crew-cleanup-a", "qlawkus-crew-cleanup-fail"), deletedConversations);
    }

    @Test
    void compactionExceptionSettlesWorkerFailedWithClearReason() {
        String message =
                "Conversation 'qlawkus-crew-x-a' (profile 'crew') exceeds usable context window (30976): 41200 tokens";
        CrewService service = new CrewService(
                settings(true, 4, 2, Duration.ofMinutes(1), 4000, 20),
                new CrewStore(state.resolve("crews")),
                (conversation, prompt, origin) -> {
                    throw new RuntimeException("agent turn aborted", new CompactionException(message));
                },
                executor,
                new CopyOnWriteArrayList<>()::add,
                text -> text,
                Clock.systemUTC());

        Crew started = service.start("research", List.of(new CrewTask("a", "oversized task")), ORIGIN);
        await(() -> service.status(started.id()).settled());

        Crew settled = service.status(started.id());
        assertTrue(settled.settled());
        CrewWorker worker = settled.workers().getFirst();
        assertEquals(WorkerState.FAILED, worker.state());
        assertTrue(worker.error() != null && worker.error().contains("30976") && worker.error().contains("41200"),
                "Expected clear compaction reason on worker error, got: " + worker.error());
    }

    private static WorkingMemoryStore recordingStore(List<String> deletedConversations) {
        return new WorkingMemoryStore() {
            @Override
            public List<ChatMessage> getMessages(String memoryId) {
                return List.of();
            }

            @Override
            public void updateMessages(String memoryId, List<ChatMessage> messages) {
            }

            @Override
            public void appendMessages(String memoryId, List<ChatMessage> messages, boolean completesTurn) {
            }

            @Override
            public void deleteMessages(String memoryId) {
                deletedConversations.add(memoryId);
            }

            @Override
            public void archiveMessages(String memoryId) {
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
            }

            @Override
            public void verifyWritable() {
            }
        };
    }
}
