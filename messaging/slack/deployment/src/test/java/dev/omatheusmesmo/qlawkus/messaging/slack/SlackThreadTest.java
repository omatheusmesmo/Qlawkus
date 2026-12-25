package dev.omatheusmesmo.qlawkus.messaging.slack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.session.NativeThreadSessionSupport.NewSessionPlace;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;

class SlackThreadTest {

    private InMemorySessionStore store;
    private SlackApiClient apiClient;
    private SlackConfig config;
    private SlackSessionThreads threads;

    @BeforeEach
    void setUp() {
        store = new InMemorySessionStore();
        apiClient = mock(SlackApiClient.class);
        config = mock(SlackConfig.class);
        when(config.botToken()).thenReturn("xoxb-test");
        threads = new SlackSessionThreads(store, apiClient, config);
    }

    @Test
    void threadTsIsReadFromTheEvent() {
        SlackEvent.InnerEvent event = new SlackEvent.InnerEvent("message", "U1", "hello", "C1", "channel", "1700.0002",
                "1700.0001");
        MessagingMessage mapped = threads.mapEvent(event);

        assertEquals("C1", mapped.chatId());
        assertEquals("1700.0002", mapped.threadId());
        assertEquals("C1", mapped.replyChatId());
    }

    @Test
    void newPostsTheThreadRootAndBindsIt() {
        when(apiClient.postCard(any(), any()))
                .thenReturn(new SlackApiClient.ApiResponse(true, "1700.0099", null));

        MessagingMessage command = MessagingMessage.text("slack", "C1", "U1", "/new Payroll");
        Optional<NewSessionPlace> place = threads.placeForNew(command, "Payroll");

        assertTrue(place.isPresent());
        assertEquals(new SessionBinding("slack", "C1", "1700.0099"), place.get().binding());
        ArgumentCaptor<SlackApiClient.CardMessageRequest> sent = ArgumentCaptor
                .forClass(SlackApiClient.CardMessageRequest.class);
        verify(apiClient).postCard(any(), sent.capture());
        assertEquals("C1", sent.getValue().channel());
    }

    @Test
    void repliesCarryThreadTsWhenSending() {
        SlackProviderAdapter adapter = new SlackProviderAdapter();
        adapter.apiClient = apiClient;
        adapter.config = config;
        adapter.orchestrator = mock(dev.omatheusmesmo.qlawkus.messaging.MessagingOrchestrator.class);
        adapter.brand = new dev.omatheusmesmo.qlawkus.brand.BrandTokens("Qlawkus", "#F5821F", "#43A35F", "#C0392B",
                Optional.empty(), "");
        adapter.sessionThreads = threads;

        when(apiClient.postMessage(any(), any())).thenReturn(new SlackApiClient.ApiResponse(true, "1700.0003", null));
        adapter.send("C1", Optional.of("1700.0002"), "done").await().indefinitely();

        ArgumentCaptor<SlackApiClient.PostMessageRequest> sent = ArgumentCaptor
                .forClass(SlackApiClient.PostMessageRequest.class);
        verify(apiClient).postMessage(any(), sent.capture());
        assertEquals("1700.0002", sent.getValue().threadTs());
    }

    @Test
    void aBoundThreadAddsTaskContext() {
        Instant now = Instant.parse("2026-12-10T12:00:00Z");
        store.save(new Session("task-1", SessionKind.TASK, SessionStatus.ACTIVE, Lifetime.PERSISTENT, null, "Payroll",
                null, null, now, now, now, null, null,
                List.of(new SessionBinding("slack", "C1", "1700.0002"))));

        SlackEvent.InnerEvent event = new SlackEvent.InnerEvent("message", "U1", "hello", "C1", "channel", "1700.0002",
                "1700.0003");
        MessagingMessage mapped = threads.mapEvent(event);

        assertTrue(mapped.context().contains("Payroll"), mapped.context());
    }
}
