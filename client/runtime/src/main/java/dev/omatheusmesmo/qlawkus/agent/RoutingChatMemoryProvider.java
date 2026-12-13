package dev.omatheusmesmo.qlawkus.agent;

import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import dev.omatheusmesmo.qlawkus.agent.ledger.LedgerChatMemory;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkiverse.langchain4j.compaction.CompactionProfiles;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Routes chat memory by conversation identifier: crew worker conversations use the named {@code crew}
 * compaction profile, while non-crew conversations use the {@code owner} compaction profile when
 * enabled or fall back to the configured message-window memory backed by {@link WorkingMemoryStore}. With the task
 * ledger on, every memory is wrapped in a {@link LedgerChatMemory} so the model sees the ledger on every round.
 */
@ApplicationScoped
public class RoutingChatMemoryProvider implements ChatMemoryProvider {

    public static final String CREW_PROFILE = "crew";
    public static final String OWNER_PROFILE = "owner";

    private final CompactionProfiles compactionProfiles;
    private final ChatMemoryStore store;
    private final AgentConfig config;
    private final TaskLedgers ledgers;

    @Inject
    public RoutingChatMemoryProvider(
            CompactionProfiles compactionProfiles,
            ChatMemoryStore store,
            AgentConfig config,
            TaskLedgers ledgers) {
        this.compactionProfiles = compactionProfiles;
        this.store = store;
        this.config = config;
        this.ledgers = ledgers;
    }

    @Override
    public ChatMemory get(Object memoryId) {
        ChatMemory memory = route(memoryId);
        return ledgers.enabled() ? new LedgerChatMemory(memory, ledgers) : memory;
    }

    private ChatMemory route(Object memoryId) {
        if (memoryId != null && ConversationId.isCrew(memoryId.toString())) {
            return compactionProfiles.provider(CREW_PROFILE).get(memoryId);
        }
        if (config.memory().compaction() == AgentConfig.Memory.Compaction.ON) {
            return compactionProfiles.provider(OWNER_PROFILE).get(memoryId);
        }
        return MessageWindowChatMemory.builder()
                .id(memoryId)
                .maxMessages(config.memory().maxMessages())
                .chatMemoryStore(store)
                .build();
    }
}
