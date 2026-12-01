package dev.omatheusmesmo.qlawkus.messaging.telegram;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.omatheusmesmo.qlawkus.messaging.MessagingOrchestrator;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import io.smallrye.mutiny.Uni;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatcher;
import org.mockito.InOrder;

class TelegramReactionTest {

    private static final String TOKEN = "123:token";
    private static final String EYES = "👀";
    private static final String WRITING = "✍";
    private static final long OWNER_MESSAGE = 900L;

    private TelegramProviderAdapter adapter;
    private TelegramBotClient botClient;
    private MessagingOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        adapter = new TelegramProviderAdapter();
        botClient = mock(TelegramBotClient.class);
        orchestrator = mock(MessagingOrchestrator.class);
        TelegramConfig config = mock(TelegramConfig.class);
        adapter.botClient = botClient;
        adapter.orchestrator = orchestrator;
        adapter.authService = mock(MessagingAuthService.class);
        adapter.config = config;
        when(config.botToken()).thenReturn(Optional.of(TOKEN));
        when(orchestrator.process(any())).thenReturn(Uni.createFrom().voidItem());
    }

    @Test
    void aTurnAcknowledgesWithEyesAndRemovesTheReactionWhenTheReplyIsSent() {
        adapter.receiveUpdate(ownerMessage("hello")).await().indefinitely();

        InOrder order = inOrder(botClient);
        order.verify(botClient).setMessageReaction(eq(TOKEN), argThat(reacts(EYES)));
        order.verify(botClient).setMessageReaction(eq(TOKEN), argThat(reacts()));
    }

    @Test
    void aFailedTurnStillRemovesTheReaction() {
        when(orchestrator.process(any())).thenReturn(Uni.createFrom().failure(new IllegalStateException("model down")));

        assertThrows(IllegalStateException.class, () -> adapter.receiveUpdate(ownerMessage("hello")).await().indefinitely());

        verify(botClient).setMessageReaction(eq(TOKEN), argThat(reacts(EYES)));
        verify(botClient).setMessageReaction(eq(TOKEN), argThat(reacts()));
    }

    @Test
    void aTurnPastTheDelayAddsTheWritingReactionBeforeItIsRemoved() {
        adapter.reactionDelay = Duration.ofMillis(50);
        when(orchestrator.process(any())).thenReturn(Uni.createFrom().voidItem()
                .onItem().delayIt().by(Duration.ofMillis(400)));

        adapter.receiveUpdate(ownerMessage("write a long report")).await().indefinitely();

        InOrder order = inOrder(botClient);
        order.verify(botClient).setMessageReaction(eq(TOKEN), argThat(reacts(EYES)));
        order.verify(botClient, timeout(2_000)).setMessageReaction(eq(TOKEN), argThat(reacts(WRITING)));
        order.verify(botClient).setMessageReaction(eq(TOKEN), argThat(reacts()));
    }

    @Test
    void aQuickTurnNeverAddsTheWritingReaction() {
        adapter.reactionDelay = Duration.ofMillis(300);

        adapter.receiveUpdate(ownerMessage("hello")).await().indefinitely();

        verify(botClient, after(700).never()).setMessageReaction(eq(TOKEN), argThat(reacts(WRITING)));
    }

    @Test
    void aRejectedReactionDoesNotFailTheTurn() {
        doThrow(new IllegalStateException("REACTION_INVALID")).when(botClient)
                .setMessageReaction(any(), any());

        assertDoesNotThrow(() -> adapter.receiveUpdate(ownerMessage("hello")).await().indefinitely());
        verify(orchestrator).process(any());
    }

    private static TelegramUpdate ownerMessage(String text) {
        return new TelegramUpdate(1L, new TelegramUpdate.TelegramMessage(OWNER_MESSAGE,
                new TelegramUpdate.TelegramUser(7L, "Owner", null),
                new TelegramUpdate.TelegramChat(42L, "private"), text, null));
    }

    private static ArgumentMatcher<TelegramBotClient.SetMessageReactionRequest> reacts(String... emoji) {
        List<String> expected = List.of(emoji);
        return request -> request.messageId() == OWNER_MESSAGE
                && request.reaction().stream().map(TelegramBotClient.ReactionType::emoji).toList().equals(expected);
    }
}
