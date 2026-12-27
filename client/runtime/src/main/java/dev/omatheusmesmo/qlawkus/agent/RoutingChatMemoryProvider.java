package dev.omatheusmesmo.qlawkus.agent;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.agent.ledger.TurnContextChatMemory;
import dev.omatheusmesmo.qlawkus.approval.UnseenAddressGuard;
import dev.omatheusmesmo.qlawkus.cognition.CurrentTime;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.tool.reread.RereadGuard;
import dev.omatheusmesmo.qlawkus.tool.reread.RereadGuardChatMemory;
import io.quarkiverse.langchain4j.compaction.CompactionProfiles;

/**
 * Routes chat memory by conversation identifier: crew worker conversations use the named {@code crew}
 * compaction profile, while non-crew conversations use the {@code owner} compaction profile when
 * enabled or fall back to the configured message-window memory backed by {@link WorkingMemoryStore}. Every memory
 * is wrapped in a {@link TurnContextChatMemory} so the model sees the time, a change of the owner's language and the task
 * ledger on every round.
 * A {@link RereadGuardChatMemory} sits under it, where the messages are the ones the model gets but still without that
 * context, and learns which file reads the request shows in full. It is there with the guard off too, for the pointers
 * a conversation already stored. The same place tells the {@link UnseenAddressGuard} what the model was shown.
 */
@ApplicationScoped
public class RoutingChatMemoryProvider implements ChatMemoryProvider {

    public static final String CREW_PROFILE = "crew";
    public static final String OWNER_PROFILE = "owner";

    private final CompactionProfiles compactionProfiles;
    private final ChatMemoryStore store;
    private final AgentConfig config;
    private final TaskLedgers ledgers;
    private final CurrentTime time;
    private final RereadGuard rereads;
    private final UnseenAddressGuard addresses;
    private final ReplyLanguageResolver languages;

    @Inject
    public RoutingChatMemoryProvider(
            CompactionProfiles compactionProfiles,
            ChatMemoryStore store,
            AgentConfig config,
            TaskLedgers ledgers,
            CurrentTime time,
            RereadGuard rereads,
            UnseenAddressGuard addresses,
            ReplyLanguageResolver languages) {
        this.compactionProfiles = compactionProfiles;
        this.store = store;
        this.config = config;
        this.ledgers = ledgers;
        this.time = time;
        this.rereads = rereads;
        this.addresses = addresses;
        this.languages = languages;
    }

    @Override
    public ChatMemory get(Object memoryId) {
        return new TurnContextChatMemory(new RereadGuardChatMemory(route(memoryId), rereads, addresses::shown),
                ledgers, () -> now(memoryId));
    }

    private String now(Object memoryId) {
        String language = memoryId == null ? "" : languages.changeNote(memoryId.toString());
        return language.isEmpty() ? time.sentence() : time.sentence() + "\n" + language;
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
