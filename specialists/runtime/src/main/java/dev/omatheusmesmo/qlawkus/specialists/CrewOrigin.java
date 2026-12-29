package dev.omatheusmesmo.qlawkus.specialists;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * The conversation that started a crew, and the chat its approvals and completion notice go to.
 *
 * @param readOutside whether the turn that started it had read content from outside, so its workers ask as it would
 */
@RegisterForReflection
public record CrewOrigin(String memoryId, String providerId, String chatId, boolean readOutside) {

    public CrewOrigin(String memoryId, String providerId, String chatId) {
        this(memoryId, providerId, chatId, false);
    }

    boolean hasChat() {
        return providerId != null && chatId != null;
    }
}
