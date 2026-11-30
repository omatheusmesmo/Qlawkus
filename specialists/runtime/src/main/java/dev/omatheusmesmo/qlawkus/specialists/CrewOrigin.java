package dev.omatheusmesmo.qlawkus.specialists;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** The conversation that started a crew, and the chat its approvals and completion notice go to. */
@RegisterForReflection
public record CrewOrigin(String memoryId, String providerId, String chatId) {

    boolean hasChat() {
        return providerId != null && chatId != null;
    }
}
