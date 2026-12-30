package dev.omatheusmesmo.qlawkus.messaging.telegram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import io.quarkus.rest.client.reactive.ClientQueryParam;
import io.smallrye.mutiny.Uni;

class TelegramPollerTest {

    private final TelegramBotClient botClient = Mockito.mock(TelegramBotClient.class);

    @Test
    void pollOnce_advancesOffsetPastHighestUpdateId() {
        TelegramPoller poller = new TelegramPoller(null, botClient, null);
        when(botClient.getUpdates("tok", 0, 25)).thenReturn(
                new TelegramBotClient.GetUpdatesResponse(true,
                        List.of(new TelegramUpdate(5L, null), new TelegramUpdate(7L, null))));

        assertEquals(8L, poller.pollOnce("tok", 0));
    }

    @Test
    void pollOnce_hands_a_button_press_to_the_adapter_and_ignores_empty_updates() {
        TelegramProviderAdapter adapter = Mockito.mock(TelegramProviderAdapter.class);
        TelegramPoller poller = new TelegramPoller(null, botClient, adapter);
        TelegramUpdate press = new TelegramUpdate(9L, null,
                new TelegramUpdate.TelegramCallbackQuery("cb", null, null, "qa:approve:x"));
        when(adapter.handleCallback(press)).thenReturn(Uni.createFrom().voidItem());
        when(botClient.getUpdates("tok", 0, 25)).thenReturn(
                new TelegramBotClient.GetUpdatesResponse(true, List.of(press, new TelegramUpdate(10L, null))));

        assertEquals(11L, poller.pollOnce("tok", 0));
        Mockito.verify(adapter, Mockito.timeout(2_000)).handleCallback(press);
        Mockito.verifyNoMoreInteractions(adapter);
    }

    @Test
    void pollOnce_hands_a_reaction_to_the_adapter() {
        TelegramProviderAdapter adapter = Mockito.mock(TelegramProviderAdapter.class);
        TelegramPoller poller = new TelegramPoller(null, botClient, adapter);
        TelegramUpdate reaction = new TelegramUpdate(9L, null, null,
                new TelegramUpdate.TelegramMessageReaction(null, 991L, null, List.of(), List.of()));
        when(adapter.handleReaction(reaction)).thenReturn(Uni.createFrom().voidItem());
        when(botClient.getUpdates("tok", 0, 25)).thenReturn(
                new TelegramBotClient.GetUpdatesResponse(true, List.of(reaction)));

        assertEquals(10L, poller.pollOnce("tok", 0));
        Mockito.verify(adapter, Mockito.timeout(2_000)).handleReaction(reaction);
        Mockito.verifyNoMoreInteractions(adapter);
    }

    /** Telegram sends only the kinds of update that are asked for, and reactions are never among the ones it assumes. */
    @Test
    void bothWaysOfReceivingAskForMessagesButtonsAndReactions() throws NoSuchMethodException {
        String polled = TelegramBotClient.class.getMethod("getUpdates", String.class, long.class, int.class)
                .getAnnotation(ClientQueryParam.class).value()[0];

        assertEquals("[\"message\",\"callback_query\",\"message_reaction\"]", polled);
        assertEquals(List.of("message", "callback_query", "message_reaction"),
                new TelegramBotClient.SetWebhookRequest("https://bot.example.test", "s").allowedUpdates());
    }

    @Test
    void pollOnce_emptyBatchKeepsOffset() {
        TelegramPoller poller = new TelegramPoller(null, botClient, null);
        when(botClient.getUpdates("tok", 3, 25)).thenReturn(
                new TelegramBotClient.GetUpdatesResponse(true, List.of()));

        assertEquals(3L, poller.pollOnce("tok", 3));
    }
}
