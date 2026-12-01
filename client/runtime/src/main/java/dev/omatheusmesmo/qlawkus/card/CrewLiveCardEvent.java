package dev.omatheusmesmo.qlawkus.card;

import java.util.Optional;

/**
 * A live crew card for the chat that started the crew. The channel card stays minimal (title and progress);
 * optional {@code threadLine} is detail for a companion thread when the platform has one.
 */
public record CrewLiveCardEvent(String providerId, String chatId, String crewId, MessageCard channelCard,
        Phase phase, Optional<String> threadLine) {

    public enum Phase {
        STARTED,
        PROGRESS,
        SETTLED
    }
}
