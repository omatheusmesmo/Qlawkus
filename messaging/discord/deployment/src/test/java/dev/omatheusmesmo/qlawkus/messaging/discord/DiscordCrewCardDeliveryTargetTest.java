package dev.omatheusmesmo.qlawkus.messaging.discord;

import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DiscordCrewCardDeliveryTargetTest {

    @Test
    void crewIdFromFooterReadsTheIdBeforeTheFullStop() {
        assertEquals(Optional.of("7f3a"),
                DiscordCrewCardDeliveryTarget.crewIdFromFooter(
                        "Crew id: 7f3a. Ask me for the details of any worker."));
    }

    @Test
    void finishCardGoesToTheThreadWhenOneIsOpen() {
        DiscordCrewSessions sessions = new DiscordCrewSessions();
        sessions.remember("7f3a", new DiscordCrewSessions.Session("100", "200", Optional.of("999")));
        DiscordCrewCardDeliveryTarget target = new DiscordCrewCardDeliveryTarget(sessions);
        MessageCard card = MessageCard.builder(CardKind.CREW, CardState.DONE, "Crew finished")
                .line(new OwnedText("release"))
                .footer("Crew id: 7f3a. Ask me for the details.")
                .build();

        assertEquals("999", target.targetChatId("discord", "100", card));
    }
}
