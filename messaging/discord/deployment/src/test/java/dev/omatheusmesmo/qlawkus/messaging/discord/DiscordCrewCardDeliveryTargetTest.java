package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;

class DiscordCrewCardDeliveryTargetTest {

    @Test
    void crewIdFromFooterReadsTheIdBeforeTheFullStop() {
        assertEquals(Optional.of("7f3a"),
                DiscordCrewCardDeliveryTarget.crewIdFromFooter(
                        "Crew id: 7f3a. Ask me for the details of any worker."));
    }

    @Test
    void finishCardGoesToTheThreadWhenOneIsOpen() {
        DiscordCrewSessions sessions = new DiscordCrewSessions(new InMemorySessionStore());
        sessions.remember("7f3a", new DiscordCrewSessions.CrewPlace("100", "200", Optional.of("999")));
        DiscordCrewCardDeliveryTarget target = new DiscordCrewCardDeliveryTarget(sessions);
        MessageCard card = MessageCard.builder(CardKind.CREW, CardState.DONE, "Crew finished")
                .line(new OwnedText("release"))
                .footer("Crew id: 7f3a. Ask me for the details.")
                .build();

        assertEquals("999", target.targetChatId("discord", "100", card));
    }

    @Test
    void aCrewLivesInItsThreadOnDiscordOnly() {
        DiscordCrewSessions sessions = new DiscordCrewSessions(new InMemorySessionStore());
        sessions.remember("7f3a", new DiscordCrewSessions.CrewPlace("100", "200", Optional.of("999")));
        DiscordCrewCardDeliveryTarget target = new DiscordCrewCardDeliveryTarget(sessions);

        assertEquals(Optional.of("999"), target.crewChatId("discord", "7f3a"));
        assertEquals(Optional.empty(), target.crewChatId("telegram", "7f3a"));
        assertEquals(Optional.empty(), target.crewChatId("discord", "other"));
    }
}
