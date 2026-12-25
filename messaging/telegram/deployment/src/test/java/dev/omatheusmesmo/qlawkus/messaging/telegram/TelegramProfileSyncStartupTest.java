package dev.omatheusmesmo.qlawkus.messaging.telegram;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TelegramProfileSyncStartupTest {

    private TelegramProfileSync profileSync;
    private TelegramBotClient botClient;
    private TelegramConfig config;

    @BeforeEach
    void setUp() {
        botClient = mock(TelegramBotClient.class);
        config = mock(TelegramConfig.class);
        profileSync = new TelegramProfileSync(config, botClient, null);
    }

    @Test
    void aDisabledSyncNeverCallsTheBotApi() {
        when(config.syncProfile()).thenReturn(false);
        when(config.botToken()).thenReturn(Optional.of("123:token"));

        profileSync.onStart(null);

        verifyNoInteractions(botClient);
    }

    @Test
    void withoutABotTokenThereIsNothingToSync() {
        when(config.syncProfile()).thenReturn(true);
        when(config.botToken()).thenReturn(Optional.empty());

        profileSync.onStart(null);

        verifyNoInteractions(botClient);
    }
}
