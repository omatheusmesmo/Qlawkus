package dev.omatheusmesmo.qlawkus.messaging.telegram;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CrewLiveCardEvent;
import dev.omatheusmesmo.qlawkus.card.CrewLiveCardEvent.Phase;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import io.smallrye.mutiny.Uni;

class TelegramCrewLiveCardListenerTest {

    private static final String CHAT = "42";
    private static final String CREW = "crew-1";

    private TelegramProviderAdapter adapter;
    private TelegramCrewLiveCardListener listener;

    @BeforeEach
    void setUp() {
        adapter = mock(TelegramProviderAdapter.class);
        listener = new TelegramCrewLiveCardListener(adapter);
    }

    @Test
    void theCrewIsOneMessageEditedInPlaceAsWorkersSettle() {
        MessageCard started = card("Crew running", CardState.WORKING);
        MessageCard halfway = card("Crew running 1/2", CardState.WORKING);
        MessageCard done = card("Crew finished", CardState.DONE);
        when(adapter.sendCard(CHAT, started)).thenReturn(Uni.createFrom().item(Optional.of("77")));
        when(adapter.updateCard(eq(CHAT), eq("77"), any())).thenReturn(Uni.createFrom().item(Optional.of("77")));

        listener.onCrewLiveCard(event(Phase.STARTED, started));
        listener.onCrewLiveCard(event(Phase.PROGRESS, halfway));
        listener.onCrewLiveCard(event(Phase.SETTLED, done));

        verify(adapter, times(1)).sendCard(eq(CHAT), any(MessageCard.class));
        verify(adapter).updateCard(CHAT, "77", halfway);
        verify(adapter).updateCard(CHAT, "77", done);
    }

    @Test
    void anEditThatHadToBeSentAgainMovesTheCardToTheNewMessage() {
        MessageCard started = card("Crew running", CardState.WORKING);
        MessageCard halfway = card("Crew running 1/2", CardState.WORKING);
        MessageCard done = card("Crew finished", CardState.DONE);
        when(adapter.sendCard(CHAT, started)).thenReturn(Uni.createFrom().item(Optional.of("77")));
        when(adapter.updateCard(CHAT, "77", halfway)).thenReturn(Uni.createFrom().item(Optional.of("78")));
        when(adapter.updateCard(CHAT, "78", done)).thenReturn(Uni.createFrom().item(Optional.of("78")));

        listener.onCrewLiveCard(event(Phase.STARTED, started));
        listener.onCrewLiveCard(event(Phase.PROGRESS, halfway));
        listener.onCrewLiveCard(event(Phase.SETTLED, done));

        verify(adapter).updateCard(CHAT, "78", done);
    }

    @Test
    void aCardOfAnotherPlatformIsLeftAlone() {
        MessageCard started = card("Crew running", CardState.WORKING);

        listener.onCrewLiveCard(new CrewLiveCardEvent("discord", CHAT, CREW, started, Phase.STARTED,
                Optional.empty()));

        verify(adapter, never()).sendCard(any(String.class), any(MessageCard.class));
    }

    @Test
    void aProgressUpdateForACrewWithNoCardIsNotSentAsANewMessage() {
        listener.onCrewLiveCard(event(Phase.PROGRESS, card("Crew running 1/2", CardState.WORKING)));

        verify(adapter, never()).sendCard(any(String.class), any(MessageCard.class));
        verify(adapter, never()).updateCard(any(), any(), any());
    }

    @Test
    void aSettledCrewIsForgottenSoALateUpdateDoesNotEditItsMessage() {
        MessageCard started = card("Crew running", CardState.WORKING);
        MessageCard done = card("Crew finished", CardState.DONE);
        when(adapter.sendCard(CHAT, started)).thenReturn(Uni.createFrom().item(Optional.of("77")));
        when(adapter.updateCard(eq(CHAT), eq("77"), any())).thenReturn(Uni.createFrom().item(Optional.of("77")));

        listener.onCrewLiveCard(event(Phase.STARTED, started));
        listener.onCrewLiveCard(event(Phase.SETTLED, done));
        listener.onCrewLiveCard(event(Phase.PROGRESS, started));

        verify(adapter, times(1)).updateCard(any(), any(), any());
    }

    @Test
    void aProgressEventThatLeavesTheCardUnchangedEditsNothing() {
        MessageCard started = card("Crew running", CardState.WORKING);
        when(adapter.sendCard(CHAT, started)).thenReturn(Uni.createFrom().item(Optional.of("77")));

        listener.onCrewLiveCard(event(Phase.STARTED, started));
        listener.onCrewLiveCard(event(Phase.PROGRESS, card("Crew running", CardState.WORKING)));

        verify(adapter, never()).updateCard(any(), any(), any());
    }

    @Test
    void aFailingSendDoesNotEscapeTheListener() {
        MessageCard started = card("Crew running", CardState.WORKING);
        when(adapter.sendCard(CHAT, started)).thenReturn(Uni.createFrom().failure(new IllegalStateException("down")));

        assertDoesNotThrow(() -> listener.onCrewLiveCard(event(Phase.STARTED, started)));
    }

    private static CrewLiveCardEvent event(Phase phase, MessageCard card) {
        return new CrewLiveCardEvent("telegram", CHAT, CREW, card, phase, Optional.empty());
    }

    private static MessageCard card(String title, CardState state) {
        return MessageCard.builder(CardKind.CREW, state, title).line(new OwnedText("worker lines")).build();
    }
}
