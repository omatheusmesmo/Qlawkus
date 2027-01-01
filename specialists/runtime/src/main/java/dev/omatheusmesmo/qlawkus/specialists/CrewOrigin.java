package dev.omatheusmesmo.qlawkus.specialists;

import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * The conversation that started a crew, and the chat its approvals and completion notice go to.
 *
 * @param readOutside whether the turn that started it had read content from outside, so its workers ask as it would
 * @param scheduled whether a schedule started it, so nobody is waiting for it
 */
@RegisterForReflection
public record CrewOrigin(String memoryId, String providerId, String chatId, boolean readOutside, boolean scheduled) {

    public CrewOrigin(String memoryId, String providerId, String chatId) {
        this(memoryId, providerId, chatId, false);
    }

    public CrewOrigin(String memoryId, String providerId, String chatId, boolean readOutside) {
        this(memoryId, providerId, chatId, readOutside, false);
    }

    static CrewOrigin ofSchedule(String memoryId, String providerId, String chatId) {
        return new CrewOrigin(memoryId, providerId, chatId, false, true);
    }

    MessageOrigin messages() {
        return scheduled ? MessageOrigin.SCHEDULED_CREW : MessageOrigin.CREW;
    }

    boolean hasChat() {
        return providerId != null && chatId != null;
    }
}
