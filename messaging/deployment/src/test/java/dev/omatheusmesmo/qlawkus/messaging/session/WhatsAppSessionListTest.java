package dev.omatheusmesmo.qlawkus.messaging.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities.Feature;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.ProviderRegistry;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;

class WhatsAppSessionListTest {

    private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");

    private SessionStore store;
    private SessionControlCards cards;

    @BeforeEach
    void setUp() {
        store = mock(SessionStore.class);
        ProviderRegistry providers = mock(ProviderRegistry.class);
        when(providers.capabilitiesOf("whatsapp")).thenReturn(ChannelCapabilities.of(65536, 10, Feature.BUTTONS));
        cards = new SessionControlCards(store, providers);
    }

    @Test
    void capsInteractiveRowsAndOffersMoreWithTextFallback() {
        List<Session> sessions = new ArrayList<>();
        for (int index = 1; index <= 12; index++) {
            sessions.add(task("task-" + index, "Task " + index));
        }
        when(store.list(SessionStatus.ACTIVE, SessionStatus.SUSPENDED)).thenReturn(sessions);

        List<MessageCard> overview = cards.overview(MessagingMessage.text("whatsapp", "55", "owner", "/sessions"));

        assertEquals(2, overview.size());
        MessageCard interactive = overview.getFirst();
        assertEquals(10, interactive.actions().size());
        assertTrue(interactive.actions().stream().anyMatch(action -> "More sessions".equals(action.label())));
        assertTrue(overview.get(1).lines().getFirst().value().contains("Task 10"));
        assertTrue(overview.get(1).lines().getFirst().value().contains("Task 12"));
    }

    private static Session task(String id, String title) {
        return new Session(id, SessionKind.TASK, SessionStatus.ACTIVE, Lifetime.PERSISTENT, null, title, null, null,
                NOW, NOW, NOW, null, null, List.of());
    }
}
