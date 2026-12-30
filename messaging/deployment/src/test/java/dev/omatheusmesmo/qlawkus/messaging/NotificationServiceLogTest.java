package dev.omatheusmesmo.qlawkus.messaging;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.net.ConnectException;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import jakarta.ws.rs.WebApplicationException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import dev.omatheusmesmo.qlawkus.guard.canary.CanaryAlarm;
import dev.omatheusmesmo.qlawkus.messaging.format.FormatterRegistry;
import dev.omatheusmesmo.qlawkus.messaging.format.MessageFormatter;
import dev.omatheusmesmo.qlawkus.messaging.logging.MessagingLogCapture;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionReplyPrefix;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import io.smallrye.mutiny.Uni;

class NotificationServiceLogTest {

    private static final Pattern ELAPSED = Pattern.compile("elapsedMs=\\d");

    private static final byte[] AUDIO = new byte[] { 1, 2, 3 };

    private NotificationService service;
    private ProviderRegistry providerRegistry;
    private ChunkingService chunkingService;
    private MessagingProvider provider;

    @BeforeEach
    void setUp() {
        providerRegistry = Mockito.mock(ProviderRegistry.class);
        FormatterRegistry formatterRegistry = Mockito.mock(FormatterRegistry.class);
        chunkingService = Mockito.mock(ChunkingService.class);
        provider = Mockito.mock(MessagingProvider.class);

        SessionStore sessionStore = Mockito.mock(SessionStore.class);
        when(sessionStore.find(any())).thenReturn(Optional.empty());
        when(providerRegistry.capabilitiesOf(any())).thenReturn(ChannelCapabilities.NONE);
        service = new NotificationService(providerRegistry, formatterRegistry, chunkingService,
                new SessionReplyPrefix(providerRegistry, sessionStore), CanaryAlarm.off());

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
        when(providerRegistry.getProvider("telegram")).thenReturn(Optional.of(provider));
        when(provider.supportedFormat()).thenReturn(MessagingFormat.PLAIN_TEXT);
        when(provider.sendText(any(), any(), any())).thenCallRealMethod();
    }

    @Test
    void deliveredReplyLogsPartsKindAndDurationWithChannelAndConversationInMdc() {
        when(chunkingService.chunk(any(), eq("telegram"))).thenReturn(List.of("secret part one", "secret part two"));
        when(provider.send(anyString(), any(Optional.class), anyString()))
                .thenReturn(Uni.createFrom().voidItem());

        try (MessagingLogCapture logs = new MessagingLogCapture()) {
            service.send("telegram", "chat-log-1", "secret part one secret part two", "conv-log-1")
                    .await().indefinitely();

            List<MessagingLogCapture.Line> delivered = logs.containing("Reply delivered");
            assertEquals(1, delivered.size(), () -> "expected one delivered line, got " + logs.lines());
            String line = delivered.get(0).message();
            assertTrue(line.contains("provider=telegram"), line);
            assertTrue(line.contains("chatId=chat-log-1"), line);
            assertTrue(line.contains("parts=2"), line);
            assertTrue(line.contains("kind=text"), line);
            assertTrue(ELAPSED.matcher(line).find(), line);
            assertEquals("telegram", delivered.get(0).mdc().get("channel"));
            assertEquals("conv-log-1", delivered.get(0).mdc().get("conversation"));
            assertNoContent(logs, "secret");
        }
    }

    @Test
    void failedDeliveryWarnsWithExceptionClassAndNoReplyText() {
        when(chunkingService.chunk(any(), eq("telegram"))).thenReturn(List.of("secret reply body"));
        when(provider.send(anyString(), any(Optional.class), anyString())).thenReturn(
                Uni.createFrom().failure(new IllegalStateException("upstream said: secret reply body")));

        try (MessagingLogCapture logs = new MessagingLogCapture()) {
            assertDoesNotThrow(() -> service.send("telegram", "chat-log-2", "secret reply body", "conv-log-2")
                    .await().indefinitely());

            List<MessagingLogCapture.Line> failed = logs.containing("Reply delivery failed");
            assertEquals(1, failed.size(), () -> "expected one failure warning, got " + logs.lines());
            assertEquals(java.util.logging.Level.WARNING, failed.get(0).level());
            String line = failed.get(0).message();
            assertTrue(line.contains("chatId=chat-log-2"), line);
            assertTrue(line.contains("sentParts=0 of 1"), line);
            assertTrue(line.endsWith(": IllegalStateException."), line);
            assertEquals("telegram", failed.get(0).mdc().get("channel"));
            assertNoContent(logs, "secret");
            assertTrue(logs.containing("Reply delivered").isEmpty());
        }
    }

    @Test
    void aRejectedReplyNamesTheHttpStatusTheProviderAnswered() {
        when(chunkingService.chunk(any(), eq("telegram"))).thenReturn(List.of("secret reply body"));
        when(provider.send(anyString(), any(Optional.class), anyString())).thenReturn(
                Uni.createFrom().failure(new WebApplicationException("rejected", 400)));

        try (MessagingLogCapture logs = new MessagingLogCapture()) {
            service.send("telegram", "chat-log-5", "secret reply body", "conv-log-5").await().indefinitely();

            List<MessagingLogCapture.Line> failed = logs.containing("Reply delivery failed");
            assertEquals(1, failed.size(), () -> "expected one failure warning, got " + logs.lines());
            String line = failed.get(0).message();
            assertTrue(line.endsWith(": WebApplicationException, HTTP 400."), line);
            assertNoContent(logs, "secret");
        }
    }

    @Test
    void aRejectedBotTokenLogsTheCauseAndTheActionForTheAdapter() {
        when(chunkingService.chunk(any(), eq("telegram"))).thenReturn(List.of("secret reply body"));
        when(provider.send(anyString(), any(Optional.class), anyString())).thenReturn(
                Uni.createFrom().failure(new WebApplicationException("rejected", 401)));

        try (MessagingLogCapture logs = new MessagingLogCapture()) {
            service.send("telegram", "chat-log-7", "secret reply body", "conv-log-7").await().indefinitely();

            String line = logs.containing("Reply delivery failed").get(0).message();
            assertTrue(line.endsWith(": WebApplicationException, HTTP 401. Check the Telegram bot token."), line);
            assertNoContent(logs, "secret");
        }
    }

    @Test
    void aRefusedConnectionLogsTheNetworkActionForTheAdapter() {
        when(chunkingService.chunk(any(), eq("telegram"))).thenReturn(List.of("secret reply body"));
        when(provider.send(anyString(), any(Optional.class), anyString())).thenReturn(
                Uni.createFrom().failure(new ConnectException("Connection refused")));

        try (MessagingLogCapture logs = new MessagingLogCapture()) {
            service.send("telegram", "chat-log-8", "secret reply body", "conv-log-8").await().indefinitely();

            String line = logs.containing("Reply delivery failed").get(0).message();
            assertTrue(line.endsWith(": ConnectException. Check network access to Telegram."), line);
        }
    }

    @Test
    void aProviderStatusAndCodeAreNamedOnTheLine() {
        when(chunkingService.chunk(any(), eq("telegram"))).thenReturn(List.of("secret reply body"));
        when(provider.send(anyString(), any(Optional.class), anyString()))
                .thenReturn(Uni.createFrom().failure(new IllegalStateException("opaque")));
        when(provider.deliveryFailure(any())).thenReturn(Optional.of(new DeliveryFailure(403, "50013")));

        try (MessagingLogCapture logs = new MessagingLogCapture()) {
            service.send("telegram", "chat-log-6", "secret reply body", "conv-log-6").await().indefinitely();

            String line = logs.containing("Reply delivery failed").get(0).message();
            assertTrue(line.endsWith(": IllegalStateException, HTTP 403, 50013. Check the Telegram bot token."), line);
            assertNoContent(logs, "secret");
        }
    }

    @Test
    void deliveredVoiceReplyLogsKindVoice() {
        when(provider.sendVoice(any(), any(), any(), any())).thenReturn(Uni.createFrom().voidItem());

        try (MessagingLogCapture logs = new MessagingLogCapture()) {
            service.sendVoice("telegram", "chat-log-3", AUDIO, "resposta.mp3", "secret caption", "conv-log-3")
                    .await().indefinitely();

            List<MessagingLogCapture.Line> delivered = logs.containing("Reply delivered");
            assertEquals(1, delivered.size(), () -> "expected one delivered line, got " + logs.lines());
            assertTrue(delivered.get(0).message().contains("kind=voice"), delivered.get(0).message());
            assertTrue(delivered.get(0).message().contains("parts=1"), delivered.get(0).message());
            assertNoContent(logs, "secret");
        }
    }

    @Test
    void failedVoiceReplyWarnsAndStillFailsSoTheCallerCanFallBackToText() {
        when(provider.sendVoice(any(), any(), any(), any()))
                .thenReturn(Uni.createFrom().failure(new IllegalStateException("tts upstream down")));

        try (MessagingLogCapture logs = new MessagingLogCapture()) {
            assertThrows(IllegalStateException.class, () -> service.sendVoice(
                    "telegram", "chat-log-4", AUDIO, "resposta.mp3", "secret caption", "conv-log-4")
                    .await().indefinitely());

            List<MessagingLogCapture.Line> failed = logs.containing("Reply delivery failed");
            assertEquals(1, failed.size(), () -> "expected one failure warning, got " + logs.lines());
            assertTrue(failed.get(0).message().contains("kind=voice"), failed.get(0).message());
            assertTrue(failed.get(0).message().endsWith(": IllegalStateException."), failed.get(0).message());
            assertNoContent(logs, "secret");
        }
    }

    private static void assertNoContent(MessagingLogCapture logs, String fragment) {
        assertTrue(logs.lines().stream().noneMatch(line -> line.message() != null && line.message().contains(fragment)),
                () -> "reply text reached a log line: " + logs.lines());
    }
}
