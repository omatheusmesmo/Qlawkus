package dev.omatheusmesmo.qlawkus.messaging.telegram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.MessagingOrchestrator;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.session.NativeThreadSessionSupport;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import io.smallrye.mutiny.Uni;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TelegramTopicTest {

    private TelegramProviderAdapter adapter;
    private TelegramBotClient botClient;
    private TelegramConfig config;
    private TelegramSessionTopics topics;
    private SessionStore store;

    @BeforeEach
    void setUp() {
        adapter = new TelegramProviderAdapter();
        botClient = mock(TelegramBotClient.class);
        config = mock(TelegramConfig.class);
        store = mock(SessionStore.class);
        topics = new TelegramSessionTopics(store, config, botClient);
        adapter.botClient = botClient;
        adapter.config = config;
        adapter.orchestrator = mock(MessagingOrchestrator.class);
        adapter.sessionTopics = topics;
        when(config.botToken()).thenReturn(Optional.of("123:token"));
        when(config.topicsEnabled()).thenReturn(true);
        when(adapter.orchestrator.process(any())).thenReturn(Uni.createFrom().voidItem());
    }

    @Test
    void aResumeButtonKeepsItsOriginTopicAndIgnoresNonTopicReplyIds() {
        adapter.authService = mock(MessagingAuthService.class);
        when(adapter.authService.isAuthorized(any())).thenReturn(true);
        var owner = new TelegramUpdate.TelegramUser(7L, "Owner", null);
        for (boolean topic : List.of(true, false)) {
            var origin = new TelegramUpdate.TelegramMessage(10L, owner,
                    new TelegramUpdate.TelegramChat(7L, "supergroup"), "Sessions", null,
                    null, null, null, null, 42, topic);
            var query = new TelegramUpdate.TelegramCallbackQuery("abc", owner, origin, "sc:r:task-invoices");
            adapter.handleCallback(new TelegramUpdate(12L, null, query)).await().indefinitely();
        }

        verify(adapter.orchestrator).process(argThat(m -> "/resume task-invoices".equals(m.text())
                && "7".equals(m.chatId()) && "42".equals(m.threadId())));
        verify(adapter.orchestrator).process(argThat(m -> "/resume task-invoices".equals(m.text())
                && "7".equals(m.chatId()) && m.threadId() == null));
    }

    @Test
    void mapUpdateReadsTopicIdWhenFlaggedAsTopicMessage() {
        TelegramUpdate update = new TelegramUpdate(1L, new TelegramUpdate.TelegramMessage(10L,
                new TelegramUpdate.TelegramUser(7L, "Owner", null),
                new TelegramUpdate.TelegramChat(7L, "private"), "hello", null, null, null, null, null, 42, true));

        MessagingMessage mapped = adapter.mapUpdate(update);

        assertEquals("42", mapped.threadId());
        assertEquals("7", mapped.chatId());
        assertEquals("7", mapped.replyChatId());
    }

    @Test
    void missingTopicIdResolvesToTheMainChatPlace() {
        TelegramUpdate update = new TelegramUpdate(1L, new TelegramUpdate.TelegramMessage(10L,
                new TelegramUpdate.TelegramUser(7L, "Owner", null),
                new TelegramUpdate.TelegramChat(7L, "private"), "hello", null));

        assertEquals(null, adapter.mapUpdate(update).threadId());
    }

    @Test
    void newCreatesForumTopicAndBindsThread() {
        when(botClient.createForumTopic(eq("123:token"), any()))
                .thenReturn(new TelegramBotClient.CreateForumTopicResponse(true,
                        new TelegramBotClient.ForumTopic(99L, "Payroll")));
        MessagingMessage message = MessagingMessage.text("telegram", "7", "u", "/new Payroll");

        Optional<NativeThreadSessionSupport.NewSessionPlace> place = topics.placeForNew(message, "Payroll");

        assertTrue(place.isPresent());
        assertEquals(new SessionBinding("telegram", "7", "99"), place.get().binding());
        verify(botClient).createForumTopic(eq("123:token"),
                eq(new TelegramBotClient.CreateForumTopicRequest("7", "Payroll")));
    }

    @Test
    void sendPassesMessageThreadId() {
        when(botClient.sendMessage(eq("123:token"), any())).thenReturn(
                new TelegramBotClient.SendMessageResponse(true, new TelegramBotClient.SentMessage(1L)));

        adapter.send("7", Optional.of("42"), "hello").await().indefinitely();

        verify(botClient).sendMessage(eq("123:token"), org.mockito.ArgumentMatchers.argThat(request ->
                request.messageThreadId() != null && request.messageThreadId() == 42L));
    }

    @Test
    void sendCardPassesMessageThreadId() {
        when(botClient.sendMessage(eq("123:token"), any())).thenReturn(
                new TelegramBotClient.SendMessageResponse(true, new TelegramBotClient.SentMessage(2L)));

        adapter.sendCard("7", Optional.of("42"), dev.omatheusmesmo.qlawkus.card.MessageCard.builder(
                        dev.omatheusmesmo.qlawkus.card.CardKind.NOTICE, dev.omatheusmesmo.qlawkus.card.CardState.DONE,
                        "Sessions")
                .line(new dev.omatheusmesmo.qlawkus.card.OwnedText("Pick one"))
                .build()).await().indefinitely();

        verify(botClient).sendMessage(eq("123:token"), org.mockito.ArgumentMatchers.argThat(request ->
                request.messageThreadId() != null && request.messageThreadId() == 42L));
    }

    @Test
    void boundTaskComesFromTheStore() {
        Instant now = Instant.parse("2026-12-10T12:00:00Z");
        when(store.findByBinding("telegram", "7", "42")).thenReturn(Optional.of(new Session("task-1",
                SessionKind.TASK, SessionStatus.ACTIVE, Lifetime.PERSISTENT, null, "Payroll", null, null, now, now, now,
                null, null, List.of(new SessionBinding("telegram", "7", "42")))));

        assertEquals("Task session: Payroll", topics.contextForTopic("7", "42"));
    }
}
