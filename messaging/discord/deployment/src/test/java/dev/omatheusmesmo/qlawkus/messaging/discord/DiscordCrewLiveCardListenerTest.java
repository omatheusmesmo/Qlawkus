package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CrewLiveCardEvent;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import io.smallrye.mutiny.Uni;

class DiscordCrewLiveCardListenerTest {

    private static final String CREW = "4f2c9a1e0b7d4c3e";

    @Test
    void theRunningCardCarriesTheCrewButtonsAndTheSettledEditDropsThem() {
        DiscordProviderAdapter adapter = mock(DiscordProviderAdapter.class);
        when(adapter.isConnected()).thenReturn(true);
        when(adapter.isGuildChannel("42")).thenReturn(false);
        when(adapter.sendCard(eq("42"), any())).thenReturn(Uni.createFrom().item(Optional.of("m1")));
        when(adapter.updateCard(eq("42"), eq("m1"), any())).thenReturn(Uni.createFrom().item(Optional.of("m1")));
        DiscordCrewLiveCardListener listener = new DiscordCrewLiveCardListener(adapter,
                new DiscordCrewSessions(new InMemorySessionStore()),
                mock(DiscordPresence.class));

        listener.onCrewLiveCard(event(CardState.WORKING, CrewLiveCardEvent.Phase.STARTED));
        listener.onCrewLiveCard(event(CardState.DONE, CrewLiveCardEvent.Phase.SETTLED));

        ArgumentCaptor<MessageCard> sent = ArgumentCaptor.forClass(MessageCard.class);
        verify(adapter).sendCard(eq("42"), sent.capture());
        assertEquals(List.of("Status", "Cancel crew"), sent.getValue().actions().stream().map(CardAction::label).toList());
        ArgumentCaptor<MessageCard> settled = ArgumentCaptor.forClass(MessageCard.class);
        verify(adapter).updateCard(eq("42"), eq("m1"), settled.capture());
        assertTrue(settled.getValue().actions().isEmpty());
    }

    private static CrewLiveCardEvent event(CardState state, CrewLiveCardEvent.Phase phase) {
        MessageCard card = MessageCard.builder(CardKind.CREW, state, "Crew running").progress(1, 2).build();
        return new CrewLiveCardEvent("discord", "42", CREW, card, phase, Optional.empty());
    }
}
