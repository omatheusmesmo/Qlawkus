package dev.omatheusmesmo.qlawkus.specialists;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.AiMessage;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;

/**
 * Writes a crew's closing text into the conversation that started it when there is no messaging chat to
 * deliver to (console REST, shared context).
 */
@ApplicationScoped
class CrewOriginDelivery {

    private final WorkingMemoryStore memory;

    @Inject
    CrewOriginDelivery(WorkingMemoryStore memory) {
        this.memory = memory;
    }

    void appendAssistant(String memoryId, String text) {
        if (memoryId == null || text == null || text.isBlank()) {
            return;
        }
        memory.appendMessages(memoryId, List.of(AiMessage.from(text)), false);
    }
}
