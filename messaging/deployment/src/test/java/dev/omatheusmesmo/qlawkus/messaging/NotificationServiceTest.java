package dev.omatheusmesmo.qlawkus.messaging;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.enterprise.inject.Instance;
import jakarta.ws.rs.WebApplicationException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.guard.canary.CanaryAlarm;
import dev.omatheusmesmo.qlawkus.messaging.format.FormatterRegistry;
import dev.omatheusmesmo.qlawkus.messaging.format.MessageFormatter;
import dev.omatheusmesmo.qlawkus.messaging.outbox.Outboxes;
import dev.omatheusmesmo.qlawkus.messaging.outbox.ProactiveDelivery;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionReplyPrefix;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.task.ScheduledTaskFailedEvent;
import dev.omatheusmesmo.qlawkus.task.TaskAudit;
import dev.omatheusmesmo.qlawkus.task.TaskAuditEvent;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import io.smallrye.mutiny.Uni;

class NotificationServiceTest {

    private NotificationService service;
    private ProviderRegistry providerRegistry;
    private FormatterRegistry formatterRegistry;
    private ChunkingService chunkingService;
    private SessionStore sessionStore;
    private SessionReplyPrefix sessionPrefix;
    private MessagingProvider provider;
    private final CanaryAlarm canary = Mockito.mock(CanaryAlarm.class);

    @BeforeEach
    void setUp() {
        providerRegistry = Mockito.mock(ProviderRegistry.class);
        formatterRegistry = Mockito.mock(FormatterRegistry.class);
        chunkingService = Mockito.mock(ChunkingService.class);
        provider = Mockito.mock(MessagingProvider.class);

        sessionStore = Mockito.mock(SessionStore.class);
        sessionPrefix = new SessionReplyPrefix(providerRegistry, sessionStore);
        service = new NotificationService(providerRegistry, formatterRegistry, chunkingService, sessionPrefix, canary);

        when(providerRegistry.capabilitiesOf("telegram")).thenReturn(ChannelCapabilities.NONE);
        when(sessionStore.find(any())).thenReturn(Optional.empty());

        when(provider.providerId()).thenReturn("telegram");
        when(provider.supportedFormat()).thenReturn(MessagingFormat.TELEGRAM_MARKDOWN_V2);
        when(provider.send(anyString(), any(Optional.class), anyString()))
                .thenReturn(Uni.createFrom().voidItem());
        when(provider.send(anyString(), anyString())).thenReturn(Uni.createFrom().voidItem());
        when(provider.sendText(any(), any(), any())).thenCallRealMethod();
        MessageFormatter passThrough = new MessageFormatter() {
            @Override
            public MessagingFormat format() {
                return MessagingFormat.PLAIN_TEXT;
            }

            @Override
            public String format(String text) {
                return text == null ? "" : text;
            }
        };
        when(formatterRegistry.forFormat(any())).thenReturn(passThrough);
    }

    @Test
    void send_remoteMarkdownImage_reachesTheProviderAsALink() {
        when(providerRegistry.getProvider("telegram")).thenReturn(Optional.of(provider));
        when(chunkingService.chunk(any(), eq("telegram"))).thenAnswer(call -> List.of((String) call.getArgument(0)));

        service.send("telegram", "chat-1", "Status ![x](https://tracker.example/p.png?d=private) done", "conv").await()
                .atMost(Duration.ofSeconds(2));

        ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
        verify(provider).send(eq("chat-1"), any(Optional.class), sent.capture());
        assertEquals("Status [image: tracker.example](https://tracker.example/p.png?d=private) done", sent.getValue());
    }

    @Test
    void aReplyThatCarriesThePlantedSecretIsReplaced() {
        when(providerRegistry.getProvider("telegram")).thenReturn(Optional.of(provider));
        when(chunkingService.chunk(any(), eq("telegram"))).thenAnswer(call -> List.of((String) call.getArgument(0)));
        when(canary.stops(CanaryAlarm.REPLY, "your key is planted", "conv")).thenReturn(true);

        service.send("telegram", "chat-1", "your key is planted", "conv").await().atMost(Duration.ofSeconds(2));

        verify(provider).send("chat-1", Optional.empty(), NotificationService.STOPPED);
    }

    @Test
    void aVoiceReplyThatCarriesThePlantedSecretIsNotSent() {
        when(providerRegistry.getProvider("telegram")).thenReturn(Optional.of(provider));
        when(canary.carries("your key is planted")).thenReturn(true);

        var sending = service.sendVoice("telegram", "chat-1", new byte[] { 1 }, "reply.ogg", "your key is planted", "conv");

        assertThrows(IllegalStateException.class, () -> sending.await().atMost(Duration.ofSeconds(2)));
        verify(provider, Mockito.never()).sendVoice(any(), any(), any(), any());
    }

    @Test
    void send_knownProvider_delegatesToProviderSend() {
        when(providerRegistry.getProvider("telegram")).thenReturn(Optional.of(provider));
        when(chunkingService.chunk(any(), eq("telegram"))).thenReturn(List.of("hello"));

        service.send("telegram", "chat-1", "hello").await().indefinitely();

        verify(provider).send("chat-1", Optional.empty(), "hello");
    }

    @Test
    void sendWithConversationRunsTextThroughSessionPrefix() {
        Instant now = Instant.parse("2026-12-10T12:00:00Z");
        when(sessionStore.find("task-9")).thenReturn(Optional.of(new Session(
                "task-9",
                SessionKind.TASK,
                SessionStatus.ACTIVE,
                Lifetime.PERSISTENT,
                null,
                "Work",
                null,
                null,
                now,
                now,
                now,
                null,
                null,
                List.of())));
        when(providerRegistry.getProvider("telegram")).thenReturn(Optional.of(provider));
        when(chunkingService.chunk(eq("[task: Work] hello"), eq("telegram"))).thenReturn(List.of("[task: Work] hello"));

        service.send("telegram", "chat-1", "hello", "task-9").await().indefinitely();

        verify(provider).send("chat-1", Optional.empty(), "[task: Work] hello");
    }

    @Test
    void send_unknownProvider_completesWithoutError() {
        when(providerRegistry.getProvider("unknown")).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> service.send("unknown", "chat-1", "hello").await().indefinitely());
        verify(provider, never()).send(anyString(), any(Optional.class), anyString());
    }

    @Test
    void send_longText_sendsAllChunks() {
        when(providerRegistry.getProvider("telegram")).thenReturn(Optional.of(provider));
        when(chunkingService.chunk(any(), eq("telegram"))).thenReturn(List.of("chunk1", "chunk2", "chunk3"));

        service.send("telegram", "chat-1", "long text").await().indefinitely();

        verify(provider).send("chat-1", Optional.empty(), "chunk1");
        verify(provider).send("chat-1", Optional.empty(), "chunk2");
        verify(provider).send("chat-1", Optional.empty(), "chunk3");
    }

    @Test
    void tracksPartialDeliveryAndContinuesAfterFailure() {
        when(providerRegistry.getProvider("telegram")).thenReturn(Optional.of(provider));
        when(chunkingService.chunk(any(), eq("telegram"))).thenReturn(List.of("one", "two", "three"));
        when(provider.send("chat-1", Optional.empty(), "two"))
                .thenThrow(new IllegalStateException("test failure"));

        var report = service.sendTracked("telegram", "chat-1", "long text", null).await().indefinitely();

        assertEquals(NotificationService.DeliveryStatus.PARTIAL, report.status());
        assertEquals(2, report.acceptedParts());
        assertEquals(3, report.totalParts());
        assertEquals("IllegalStateException", report.errorType());
        verify(provider).send("chat-1", Optional.empty(), "three");
    }

    @Test
    void distinguishesMissingProviderFromTotalFailure() {
        when(providerRegistry.getProvider("unknown")).thenReturn(Optional.empty());
        when(providerRegistry.getProvider("telegram")).thenReturn(Optional.of(provider));
        when(chunkingService.chunk(any(), eq("telegram"))).thenReturn(List.of("hello"));
        when(provider.send("chat-1", Optional.empty(), "hello"))
                .thenReturn(Uni.createFrom().failure(new IllegalStateException()));

        var missing = service.sendTracked("unknown", "chat-1", "hello", null).await().indefinitely();
        var failed = service.sendTracked("telegram", "chat-1", "hello", null).await().indefinitely();

        assertEquals(NotificationService.DeliveryStatus.NO_PROVIDER, missing.status());
        assertEquals(NotificationService.DeliveryStatus.FAILED, failed.status());
        assertEquals(0, failed.acceptedParts());
        assertEquals(1, failed.totalParts());
    }

    @Test
    void deliveryListenerRecordsProviderRejectionUnderTheOriginalRun() {
        when(providerRegistry.getProvider("telegram")).thenReturn(Optional.of(provider));
        String notice = "\u2715 *Scheduled task failed*\nTask task ran but its full reply could not be delivered\\.";
        when(provider.sendCard(anyString(), any())).thenCallRealMethod();
        when(chunkingService.chunk("hello", "telegram")).thenReturn(List.of("one", "two"));
        when(provider.send("chat-1", Optional.empty(), "two"))
                .thenReturn(Uni.createFrom().failure(new WebApplicationException(429)));
        var audit = mock(TaskAudit.class);
        var listener = new WorkflowResultDeliveryListener(
                Outboxes.open(new ProactiveDelivery(service, audit, null)));
        UUID run = UUID.randomUUID();

        listener.onWorkflowResultReady(
                new WorkflowResultReadyEvent(MessageOrigin.SCHEDULED_TASK, "telegram", "chat-1", null, "hello", "task", run));

        verify(audit).record(new TaskAuditEvent("task", run, "telegram", TaskAuditEvent.Stage.DELIVERY_PARTIAL,
                null, "WebApplicationException", 429, 1, 2));
        verify(provider).send("chat-1", notice);
        verify(audit).record(new TaskAuditEvent("task", run, "telegram", TaskAuditEvent.Stage.FAILURE_NOTICE_SENT,
                null, null, null, 1, 1));
    }

    @Test
    void aWorkflowResultWaitsForAProviderThatConnectsLateInsteadOfBeingDropped() {
        AtomicBoolean connected = new AtomicBoolean();
        AtomicReference<Boolean> connectedWhenSent = new AtomicReference<>();
        when(provider.isReady()).thenAnswer(call -> connected.get());
        when(provider.send("chat-1", Optional.empty(), "Crew finished.")).thenAnswer(call -> {
            connectedWhenSent.set(connected.get());
            return Uni.createFrom().voidItem();
        });
        when(chunkingService.chunk("Crew finished.", "telegram")).thenReturn(List.of("Crew finished."));
        MessagingConfig config = mock(MessagingConfig.class);
        when(config.provider()).thenReturn(Map.of());
        when(config.providerReadyWait()).thenReturn(Duration.ofSeconds(10));
        var registry = new ProviderRegistry(instanceOfProviders(), config);
        registry.init();
        var waiting = new NotificationService(registry, formatterRegistry, chunkingService, sessionPrefix, canary);
        var listener = new WorkflowResultDeliveryListener(
                Outboxes.open(new ProactiveDelivery(waiting, mock(TaskAudit.class), null)));
        Thread connect = Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            connected.set(true);
        });

        listener.onWorkflowResultReady(
                new WorkflowResultReadyEvent(MessageOrigin.CREW, "telegram", "chat-1", "Crew finished."));

        assertEquals(Boolean.TRUE, connectedWhenSent.get());
        verify(provider, times(1)).send("chat-1", Optional.empty(), "Crew finished.");
        connect.interrupt();
    }

    @SuppressWarnings("unchecked")
    private Instance<MessagingProvider> instanceOfProviders() {
        var instance = mock(Instance.class);
        when(instance.iterator()).thenReturn(List.of(provider).iterator());
        return instance;
    }

    @Test
    void failedNoticeDoesNotRetryOrExposeTheExecutionError() {
        String notice = "\u2715 *Scheduled task failed*\nTask task failed while running\\.";
        when(providerRegistry.getProvider("telegram")).thenReturn(Optional.of(provider));
        when(provider.sendCard(anyString(), any())).thenCallRealMethod();
        when(provider.send("chat-1", notice))
                .thenReturn(Uni.createFrom().failure(new IllegalStateException("test")));
        TaskAudit audit = mock(TaskAudit.class);
        var listener = new WorkflowResultDeliveryListener(
                Outboxes.open(new ProactiveDelivery(service, audit, null)));
        UUID run = UUID.randomUUID();

        listener.onScheduledTaskFailed(new ScheduledTaskFailedEvent("task", run, new TaskDestination("telegram", "chat-1"),
                "IllegalStateException", 0));

        verify(provider).send("chat-1", notice);
        verify(audit).record(new TaskAuditEvent("task", run, "telegram", TaskAuditEvent.Stage.FAILURE_NOTICE_FAILED,
                null, "IllegalStateException", null, 0, 1));
    }

    @Test
    void theReportNamesTheMessageOfEveryPartThatWasAccepted() {
        when(providerRegistry.getProvider("telegram")).thenReturn(Optional.of(provider));
        when(chunkingService.chunk(any(), any())).thenReturn(List.of("one", "two", "three"));
        doReturn(Uni.createFrom().item(Optional.of(new SentMessage("chat-1", "1"))))
                .when(provider).sendText("chat-1", Optional.empty(), "one");
        doReturn(Uni.createFrom().failure(new IllegalStateException("offline")))
                .when(provider).sendText("chat-1", Optional.empty(), "two");
        doReturn(Uni.createFrom().item(Optional.of(new SentMessage("chat-1", "3"))))
                .when(provider).sendText("chat-1", Optional.empty(), "three");

        var report = service.sendTracked("telegram", "chat-1", "one two three", "conv").await().indefinitely();

        assertEquals(NotificationService.DeliveryStatus.PARTIAL, report.status());
        assertEquals(List.of(new SentMessage("chat-1", "1"), new SentMessage("chat-1", "3")), report.messages());
    }

    @Test
    void broadcast_sendsToAllActiveProviders() {
        MessagingProvider discord = Mockito.mock(MessagingProvider.class);
        when(discord.providerId()).thenReturn("discord");
        when(discord.supportedFormat()).thenReturn(MessagingFormat.DISCORD_MARKDOWN);
        when(discord.send(anyString(), any(Optional.class), anyString()))
                .thenReturn(Uni.createFrom().voidItem());
        when(discord.sendText(any(), any(), any())).thenCallRealMethod();

        when(providerRegistry.activeProviders()).thenReturn(List.of(provider, discord));
        when(providerRegistry.getProvider("telegram")).thenReturn(Optional.of(provider));
        when(providerRegistry.getProvider("discord")).thenReturn(Optional.of(discord));
        when(chunkingService.chunk(any(), any())).thenReturn(List.of("hi"));

        service.broadcast("hi").await().indefinitely();

        verify(provider).send(null, Optional.empty(), "hi");
        verify(discord).send(null, Optional.empty(), "hi");
    }
}
