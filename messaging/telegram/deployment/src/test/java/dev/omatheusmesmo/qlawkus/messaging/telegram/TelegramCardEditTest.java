package dev.omatheusmesmo.qlawkus.messaging.telegram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import jakarta.ws.rs.WebApplicationException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;

class TelegramCardEditTest {

    private static final String TOKEN = "123:token";

    private TelegramProviderAdapter adapter;
    private TelegramBotClient botClient;

    @BeforeEach
    void setUp() {
        adapter = new TelegramProviderAdapter();
        botClient = mock(TelegramBotClient.class);
        TelegramConfig config = mock(TelegramConfig.class);
        adapter.botClient = botClient;
        adapter.config = config;
        when(config.botToken()).thenReturn(Optional.of(TOKEN));
    }

    @Test
    void aCardWithoutButtonsIsEditedInPlaceWhenTelegramSaysTheKeyboardIsUnchanged() {
        doThrow(new WebApplicationException("Bad Request: message is not modified", 400))
                .when(botClient).editMessageReplyMarkup(eq(TOKEN), any());

        Optional<String> ref = adapter.updateCard("42", "77", card()).await().indefinitely();

        assertEquals(Optional.of("77"), ref);
        verify(botClient, never()).sendMessage(any(), any());
    }

    private static MessageCard card() {
        return MessageCard.builder(CardKind.CREW, CardState.WORKING, "Crew running")
                .line(new OwnedText("worker lines")).build();
    }
}
