package dev.omatheusmesmo.qlawkus.messaging.discord;

import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities.Feature;
import dev.omatheusmesmo.qlawkus.attachment.AttachmentRejected;
import dev.omatheusmesmo.qlawkus.approval.ApprovalCards;
import dev.omatheusmesmo.qlawkus.messaging.approval.ApprovalCallbacks;
import dev.omatheusmesmo.qlawkus.brand.BrandTokens;
import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.messaging.DeliveryFailure;
import dev.omatheusmesmo.qlawkus.messaging.MediaDownloader;
import dev.omatheusmesmo.qlawkus.messaging.MessagingFormat;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.MessagingOrchestrator;
import dev.omatheusmesmo.qlawkus.messaging.TurnOutcome;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import discord4j.common.util.Snowflake;
import discord4j.core.GatewayDiscordClient;
import discord4j.core.event.domain.interaction.ButtonInteractionEvent;
import discord4j.core.event.domain.interaction.ChatInputAutoCompleteEvent;
import discord4j.core.event.domain.interaction.ChatInputInteractionEvent;
import discord4j.core.event.domain.interaction.InteractionCreateEvent;
import discord4j.core.object.entity.User;
import discord4j.core.object.command.Interaction;
import discord4j.core.event.domain.message.MessageCreateEvent;
import discord4j.core.event.domain.thread.ThreadChannelDeleteEvent;
import discord4j.core.event.domain.thread.ThreadChannelUpdateEvent;
import discord4j.core.object.entity.Attachment;
import discord4j.core.object.entity.Message;
import discord4j.core.object.entity.channel.MessageChannel;
import discord4j.core.spec.MessageCreateFields;
import discord4j.core.spec.InteractionCallbackSpecDeferEditMono;
import discord4j.core.spec.InteractionReplyEditSpec;
import discord4j.core.spec.MessageCreateSpec;
import discord4j.discordjson.Id;
import discord4j.discordjson.json.ApplicationEmojiDataList;
import discord4j.discordjson.json.EmojiData;
import discord4j.discordjson.json.MessageCreateRequest;
import discord4j.discordjson.json.MessageData;
import discord4j.discordjson.json.MessageEditRequest;
import discord4j.gateway.GatewayClient;
import discord4j.gateway.GatewayClientGroup;
import discord4j.gateway.intent.IntentSet;
import discord4j.rest.RestClient;
import discord4j.rest.service.EmojiService;
import discord4j.rest.entity.RestChannel;
import discord4j.rest.entity.RestMessage;
import discord4j.rest.http.client.ClientException;
import discord4j.rest.http.client.ClientRequest;
import discord4j.rest.json.response.ErrorResponse;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.smallrye.mutiny.Uni;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClientResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mockito;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.when;

class DiscordProviderAdapterTest {

    private static final BrandTokens BRAND = new BrandTokens("Qlawkus", "#F5821F", "#43A35F", "#C0392B",
            Optional.empty(), "Your own agent, on your own machine.");

    private DiscordProviderAdapter adapter;
    private DiscordConfig config;
    private MediaDownloader downloader;
    private MessagingOrchestrator orchestrator;
    private DiscordSlashCommandRegistrar registrar;
    private DiscordPresence presence;
    private DiscordAppEmojis appEmojis;

    @BeforeEach
    void setUp() {
        config = Mockito.mock(DiscordConfig.class);
        downloader = Mockito.mock(MediaDownloader.class);
        orchestrator = Mockito.mock(MessagingOrchestrator.class);
        registrar = Mockito.mock(DiscordSlashCommandRegistrar.class);
        presence = Mockito.mock(DiscordPresence.class);
        appEmojis = new DiscordAppEmojis();
        adapter = new DiscordProviderAdapter(config, downloader, orchestrator, registrar,
                Mockito.mock(MessagingAuthService.class), BRAND, presence, Mockito.mock(DiscordSlashCommands.class),
                appEmojis, DiscordTestSessions.crewSessions(new InMemorySessionStore()),
                DiscordTestSessions.taskThreads(new InMemorySessionStore()));

        when(orchestrator.process(any())).thenReturn(Uni.createFrom().voidItem());
    }

    @Test
    void providerId_isDiscord() {
        assertEquals("discord", adapter.providerId());
    }

    @Test
    void supportedFormat_isDiscordMarkdown() {
        assertEquals(MessagingFormat.DISCORD_MARKDOWN, adapter.supportedFormat());
    }

    @Test
    void onStart_withMalformedToken_logsWarningAndStaysDegraded() {
        when(config.botToken()).thenReturn(Optional.of("not-a-valid-token"));
        when(config.applicationId()).thenReturn(Optional.empty());

        // Should not throw - just log warning and return early
        adapter.onStart(null);
        
        // Gateway should not be connected
        assertNull(adapter.gateway());
        // Adapter should not be ready (degraded)
        assertFalse(adapter.isReady());
    }

    @Test
    void onStart_withEmptyToken_doesNotConnect() {
        when(config.botToken()).thenReturn(Optional.empty());

        adapter.onStart(null);

        assertNull(adapter.gateway());
        assertTrue(adapter.isReady());
    }

    @Test
    void onStart_withValidTokenFormat_doesNotThrowValidationError() {
        when(config.botToken()).thenReturn(Optional.of(VALID_TOKEN_FORMAT));
        when(config.applicationId()).thenReturn(Optional.of("123456789012345678"));

        // Use a test adapter that mocks the login to isolate validation from connection
        var testGateway = mockGateway();
        adapter = new DiscordProviderAdapter(config, downloader, orchestrator, registrar,
                Mockito.mock(MessagingAuthService.class), BRAND, presence, Mockito.mock(DiscordSlashCommands.class),
                appEmojis, new DiscordCrewSessions()) {
            @Override
            protected Mono<GatewayDiscordClient> createLoginMono(String token, IntentSet intents) {
                // Return a Mono that will complete with our mock gateway
                return Mono.just(testGateway);
            }
        };
        when(orchestrator.process(any())).thenReturn(Uni.createFrom().voidItem());

        // This should not throw a validation error ("malformed")
        assertDoesNotThrow(() -> adapter.onStart(null), "Validation should not throw for valid token format");

        // The gateway should be connected since our mock login succeeds
        assertSame(testGateway, adapter.gateway());
        assertTrue(adapter.isReady());
    }

    @Test
    void isValidTokenFormat_validatesCorrectly() {
        // Valid format: three base64url parts separated by dots
        // Parts: user-id(24).timestamp(14).signature(32) - all within validation bounds
        // user-id decodes to "123456789012345678" (18 digits), timestamp decodes to "1700000000" (10 digits = seconds)
        // signature decodes to "testtesttesttesttesttesttesttest" (clearly fake, not a real HMAC)
        assertTrue(DiscordConfig.isValidTokenFormat("MTIzNDU2Nzg5MDEyMzQ1Njc4.MTcwMDAwMDAwMA.dGVzdHRlc3R0ZXN0dGVzdHRlc3R0ZXN0dGVzdHRlc3Q"));
        // Parts: user-id(26).timestamp(18).signature(32) - all within validation bounds
        // user-id decodes to 19-digit snowflake, timestamp decodes to 13-digit milliseconds
        // signature decodes to "testtesttesttesttesttesttesttest" (clearly fake)
        assertTrue(DiscordConfig.isValidTokenFormat("MTIzNDU2Nzg5MDEyMzQ1Njc4OQ.MTcwMDAwMDAwMDAwMA.dGVzdHRlc3R0ZXN0dGVzdHRlc3R0ZXN0dGVzdHRlc3Q"));

        // Invalid: wrong number of parts
        assertFalse(DiscordConfig.isValidTokenFormat("not-a-valid-token"));
        assertFalse(DiscordConfig.isValidTokenFormat("one.two"));
        assertFalse(DiscordConfig.isValidTokenFormat("one.two.three.four"));
        assertFalse(DiscordConfig.isValidTokenFormat(""));

        // Invalid: invalid characters (not base64url)
        assertFalse(DiscordConfig.isValidTokenFormat("one.two.three!"));
        assertFalse(DiscordConfig.isValidTokenFormat("one.two.three/"));
        assertFalse(DiscordConfig.isValidTokenFormat("one.two.three+"));

        // Invalid: parts too short/long
        assertFalse(DiscordConfig.isValidTokenFormat("short.medium.long"));
        assertFalse(DiscordConfig.isValidTokenFormat("abcdefghijklmnopqrstuvwxyz12345.Yz9hYw.abcdefghijklmnopqrstuvwxyz")); // part 1 too long
    }

    @Test
    void decideApprovalButtonDefersEditAndDoesNotStripComponentsV2() {
        MessagingAuthService auth = Mockito.mock(MessagingAuthService.class);
        when(auth.isAuthorized(any())).thenReturn(true);
        String id = "0123456789abcdef0123456789abcdef";
        adapter = new DiscordProviderAdapter(config, downloader, orchestrator, registrar, auth, BRAND, presence,
                Mockito.mock(DiscordSlashCommands.class), appEmojis,
                DiscordTestSessions.crewSessions(new InMemorySessionStore()),
                DiscordTestSessions.taskThreads(new InMemorySessionStore()));
        ButtonInteractionEvent event = Mockito.mock(ButtonInteractionEvent.class);
        when(event.getCustomId()).thenReturn(ApprovalCallbacks.approve(id));
        InteractionCallbackSpecDeferEditMono defer = Mockito.mock(InteractionCallbackSpecDeferEditMono.class);
        when(defer.then(any(Mono.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(event.deferEdit()).thenReturn(defer);
        User user = Mockito.mock(User.class);
        Interaction interaction = Mockito.mock(Interaction.class);
        when(event.getInteraction()).thenReturn(interaction);
        when(interaction.getUser()).thenReturn(user);
        when(user.getId()).thenReturn(Snowflake.of(7L));
        when(interaction.getChannelId()).thenReturn(Snowflake.of(9L));

        adapter.handleApprovalButton(event).block();

        verify(event).deferEdit();
        verify(event, never()).editReply(any(InteractionReplyEditSpec.class));
        verify(orchestrator).process(any());
    }

    @Test
    void aCancelCrewPressBecomesTheFixedCrewTurnFromThePresser() {
        MessagingAuthService auth = Mockito.mock(MessagingAuthService.class);
        when(auth.isAuthorized(any())).thenReturn(true);
        adapter = new DiscordProviderAdapter(config, downloader, orchestrator, registrar, auth, BRAND, presence,
                Mockito.mock(DiscordSlashCommands.class), appEmojis,
                DiscordTestSessions.crewSessions(new InMemorySessionStore()),
                DiscordTestSessions.taskThreads(new InMemorySessionStore()));
        ButtonInteractionEvent event = Mockito.mock(ButtonInteractionEvent.class);
        when(event.getCustomId()).thenReturn("qcrew:cancel:4f2c9a1e0b7d4c3e");
        InteractionCallbackSpecDeferEditMono defer = Mockito.mock(InteractionCallbackSpecDeferEditMono.class);
        when(defer.then(any(Mono.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(event.deferEdit()).thenReturn(defer);
        User user = Mockito.mock(User.class);
        Interaction interaction = Mockito.mock(Interaction.class);
        when(event.getInteraction()).thenReturn(interaction);
        when(interaction.getUser()).thenReturn(user);
        when(user.getId()).thenReturn(Snowflake.of(7L));
        when(interaction.getChannelId()).thenReturn(Snowflake.of(9L));

        adapter.handleApprovalButton(event).block();

        ArgumentCaptor<MessagingMessage> turn = ArgumentCaptor.forClass(MessagingMessage.class);
        verify(orchestrator).process(turn.capture());
        assertTrue(turn.getValue().text().contains("cancelCrew") && turn.getValue().text().contains("4f2c9a1e0b7d4c3e"),
                turn.getValue().text());
        assertEquals("7", turn.getValue().userId());
    }

    @Test
    void failedLoginRetriesAndRegistersListenersAfterRecovery() {
        var gateway = mockGateway();
        var attempts = new AtomicInteger();
        try {
            adapter.connect(Mono.defer(() -> attempts.incrementAndGet() == 1
                    ? Mono.error(new IOException("temporary network failure"))
                    : Mono.just(gateway)));

            verify(registrar, timeout(5000)).register(gateway, "", Optional.empty());
            verify(gateway).on(MessageCreateEvent.class);
            verify(gateway).on(ChatInputInteractionEvent.class);
            verify(gateway).on(eq(ChatInputAutoCompleteEvent.class), any());
            verify(gateway).on(eq(ButtonInteractionEvent.class), any());
            assertSame(gateway, adapter.gateway());
            assertEquals(2, attempts.get());
        } finally {
            adapter.stop();
        }
    }

    @Test
    void shutdownCancelsInFlightLogin() {
        Runnable onCancel = Mockito.mock(Runnable.class);
        adapter.connect(Mono.<GatewayDiscordClient>never().doOnCancel(onCancel));

        assertNull(adapter.stop());
        verify(onCancel).run();
    }

    // Valid token format for validation tests (test fixture, NOT a real credential)
    // Parts: user-id(24).timestamp(14).signature(32) - all within validation bounds
    // user-id decodes to "123456789012345678" (18 digits), timestamp decodes to "1700000000" (10 digits = seconds)
    // signature decodes to "testtesttesttesttesttesttesttest" (clearly fake, not a real HMAC)
    private static final String VALID_TOKEN_FORMAT = "MTIzNDU2Nzg5MDEyMzQ1Njc4.MTcwMDAwMDAwMA.dGVzdHRlc3R0ZXN0dGVzdHRlc3R0ZXN0dGVzdHRlc3Q";

    @Test
    void readinessReportsGatewayStateWithoutTakingHttpReadinessDown() {
        var check = new DiscordReadinessCheck(config, adapter);
        assertReadiness(check, "disabled");

        // Invalid token format -> degraded, no connection attempt
        when(config.botToken()).thenReturn(Optional.of("fixture-token"));
        assertReadiness(check, "degraded");
        assertNull(adapter.gateway());

        // Valid token format -> degraded until connected
        when(config.botToken()).thenReturn(Optional.of(VALID_TOKEN_FORMAT));
        assertReadiness(check, "degraded");

        var gateway = mockGateway();
        var group = Mockito.mock(GatewayClientGroup.class);
        var shard = Mockito.mock(GatewayClient.class);
        when(gateway.getGatewayClientGroup()).thenReturn(group);
        when(group.getShardCount()).thenReturn(1);
        when(gateway.getGatewayClient(0)).thenReturn(Optional.of(shard));
        when(shard.isConnected()).thenReturn(Mono.just(true), Mono.just(false));
        adapter.connect(Mono.just(gateway));

        assertReadiness(check, "connected");
        assertReadiness(check, "degraded");
        assertSame(gateway, adapter.stop());
        assertReadiness(check, "degraded");
    }

    @Test
    void theProviderIsReadyOnlyOnceTheGatewayConnectsOrWhenNothingWillConnectIt() {
        assertTrue(adapter.isReady(), "no bot token, so nothing is going to connect and nobody should wait");

        // Invalid format -> degraded (not ready)
        when(config.botToken()).thenReturn(Optional.of("fixture-token"));
        assertFalse(adapter.isReady());
        assertNull(adapter.gateway());

        // Valid format -> degraded until connected
        when(config.botToken()).thenReturn(Optional.of(VALID_TOKEN_FORMAT));
        assertFalse(adapter.isReady());

        var gateway = mockGateway();
        adapter.connect(Mono.just(gateway));
        try {
            assertTrue(adapter.isReady());
        } finally {
            adapter.stop();
        }
        assertFalse(adapter.isReady());
    }

    private void assertReadiness(DiscordReadinessCheck check, String status) {
        var response = check.call().await().atMost(Duration.ofSeconds(2));
        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
        assertEquals(status, response.getData().orElseThrow().get("status"));
    }

    private GatewayDiscordClient mockGateway() {
        var gateway = Mockito.mock(GatewayDiscordClient.class);
        when(gateway.on(MessageCreateEvent.class)).thenReturn(Flux.empty());
        when(gateway.on(ChatInputInteractionEvent.class)).thenReturn(Flux.empty());
        when(gateway.on(eq(ChatInputAutoCompleteEvent.class), any())).thenReturn(Flux.empty());
        when(gateway.on(eq(ButtonInteractionEvent.class), any())).thenReturn(Flux.empty());
        when(gateway.on(eq(ThreadChannelDeleteEvent.class), any())).thenReturn(Flux.empty());
        when(gateway.on(eq(ThreadChannelUpdateEvent.class), any())).thenReturn(Flux.empty());
        return gateway;
    }

    @Test
    void anOwnersMessageIsAcknowledgedAndEndsWithTheDoneReactionOnceAnswered() {
        var message = Mockito.mock(Message.class);
        when(message.addReaction(any())).thenReturn(Mono.empty());
        when(message.removeSelfReaction(any())).thenReturn(Mono.empty());
        MessagingMessage mapped = MessagingMessage.text("discord", "42", "7", "hello");
        when(orchestrator.answer(mapped)).thenReturn(Uni.createFrom().item(TurnOutcome.ANSWERED));

        TurnOutcome outcome = adapter.runTurn(message, mapped).toCompletableFuture().join();

        assertEquals(TurnOutcome.ANSWERED, outcome);
        InOrder order = Mockito.inOrder(message);
        order.verify(message).addReaction(DiscordTurnReactions.ACKNOWLEDGED_FALLBACK);
        order.verify(message).addReaction(DiscordTurnReactions.DONE_FALLBACK);
        order.verify(message).removeSelfReaction(DiscordTurnReactions.ACKNOWLEDGED_FALLBACK);
    }

    @Test
    void aTurnWhoseReplyCouldNotBeDeliveredStillCompletesAndLosesItsReaction() {
        var message = Mockito.mock(Message.class);
        when(message.addReaction(any())).thenReturn(Mono.empty());
        when(message.removeSelfReaction(any())).thenReturn(Mono.empty());
        MessagingMessage mapped = MessagingMessage.text("discord", "42", "7", "hello");
        when(orchestrator.answer(mapped)).thenReturn(Uni.createFrom().failure(new IllegalStateException("gone")));

        TurnOutcome outcome = adapter.runTurn(message, mapped).toCompletableFuture().join();

        assertNull(outcome);
        verify(message).removeSelfReaction(DiscordTurnReactions.ACKNOWLEDGED_FALLBACK);
        verify(message, never()).addReaction(DiscordTurnReactions.DONE_FALLBACK);
        verify(presence).turnFinished();
    }

    @Test
    void receive_delegatesToOrchestrator() {
        MessagingMessage msg = MessagingMessage.text("discord", "chan-1", "user-1", "hello");

        adapter.receive(msg).await().indefinitely();

        verify(orchestrator).process(msg);
    }

    @Test
    void mapsAttachmentsWithoutDownloadingAndRejectsUnknownHosts() {
        var message = Mockito.mock(Message.class);
        var platform = Mockito.mock(Attachment.class);
        var unknown = Mockito.mock(Attachment.class);
        when(message.getContent()).thenReturn("What is this?");
        when(message.getChannelId()).thenReturn(Snowflake.of(42L));
        when(message.getAttachments()).thenReturn(List.of(platform, unknown));
        when(platform.getSize()).thenReturn(3);
        when(platform.getContentType()).thenReturn(Optional.of("image/png"));
        when(platform.getUrl()).thenReturn("https://cdn.discordapp.com/attachments/channel/item/pixel.png");
        when(unknown.getSize()).thenReturn(3);
        when(unknown.getContentType()).thenReturn(Optional.of("image/jpeg"));
        when(unknown.getUrl()).thenReturn("https://cdn.discordapp.com.example.org/attachments/image.jpg");
        var safeUri = URI.create("https://cdn.discordapp.com/attachments/channel/item/pixel.png");
        when(downloader.downloadAttachment(safeUri)).thenReturn(new byte[]{1, 2, 3});

        var ownerMessage = adapter.mapMessage(message);

        assertEquals("What is this?", ownerMessage.text());
        assertEquals(2, ownerMessage.attachments().size());
        verifyNoInteractions(downloader);
        assertThrows(AttachmentRejected.class, ownerMessage.attachments().getLast()::read);
        verifyNoInteractions(downloader);
        assertArrayEquals(new byte[]{1, 2, 3}, ownerMessage.attachments().getFirst().read());
        verify(downloader).downloadAttachment(safeUri);
    }

    @Test
    void aMessageInACrewThreadKeepsTheParentAsItsChatButIsAnsweredInTheThreadAboutThatCrew() {
        InMemorySessionStore store = new InMemorySessionStore();
        DiscordCrewSessions sessions = new DiscordCrewSessions(store);
        sessions.remember("7f3a", new DiscordCrewSessions.CrewPlace("42", "99", Optional.of("777")));
        adapter = new DiscordProviderAdapter(config, downloader, orchestrator, registrar,
                Mockito.mock(MessagingAuthService.class), BRAND, presence, Mockito.mock(DiscordSlashCommands.class),
                appEmojis, sessions, DiscordTestSessions.taskThreads(store));
        var message = Mockito.mock(Message.class);
        when(message.getContent()).thenReturn("skip archived repos");
        when(message.getChannelId()).thenReturn(Snowflake.of(777L));
        when(message.getAttachments()).thenReturn(List.of());

        MessagingMessage mapped = adapter.mapMessage(message);

        assertEquals("42", mapped.chatId());
        assertEquals("777", mapped.replyChatId());
        assertTrue(mapped.context().contains("crew 7f3a"), mapped.context());
        assertEquals("7f3a", mapped.crewId());
        assertEquals("skip archived repos", mapped.text());
    }

    @Test
    void aMessageOutsideAnyCrewThreadIsAnsweredWhereItWasWrittenWithNoContext() {
        var message = Mockito.mock(Message.class);
        when(message.getContent()).thenReturn("hello");
        when(message.getChannelId()).thenReturn(Snowflake.of(42L));
        when(message.getAttachments()).thenReturn(List.of());

        MessagingMessage mapped = adapter.mapMessage(message);

        assertEquals("42", mapped.replyChatId());
        assertEquals("", mapped.context());
    }

    @Test
    void send_gatewayNotConnected_propagatesToTheCaller() {
        assertThrows(IllegalStateException.class, () -> adapter.send("chan-1", "hello").await().indefinitely());
    }

    @Test
    void send_reusesAnEnforcedNonceWhenAConnectionDrops() {
        RestChannel channel = mockRestChannel();
        when(channel.createMessage(any(MessageCreateRequest.class)))
                .thenReturn(Mono.error(new IOException("connection closed")),
                        Mono.just(Mockito.mock(MessageData.class)));

        adapter.send("123", "hello").await().atMost(Duration.ofSeconds(3));

        var request = ArgumentCaptor.forClass(MessageCreateRequest.class);
        verify(channel, Mockito.times(2)).createMessage(request.capture());
        var attempts = request.getAllValues();
        assertEquals(attempts.getFirst().nonce().get(), attempts.getLast().nonce().get());
        assertTrue(attempts.getFirst().enforceNonce().get());
        assertTrue(attempts.getLast().enforceNonce().get());
        assertEquals("hello", attempts.getLast().content().get());
    }

    /**
     * After hours of idle the pool can hand out several connections Discord already closed, so one retry
     * is not enough: both attempts of the old policy hit a reset and the reply was lost.
     */
    @Test
    void send_survivesConsecutiveResetsFromStalePooledConnections() {
        RestChannel channel = mockRestChannel();
        when(channel.createMessage(any(MessageCreateRequest.class)))
                .thenReturn(Mono.error(new IOException("Connection reset by peer")),
                        Mono.error(new IOException("Connection reset by peer")),
                        Mono.just(Mockito.mock(MessageData.class)));

        adapter.send("123", "hello").await().atMost(Duration.ofSeconds(5));

        var request = ArgumentCaptor.forClass(MessageCreateRequest.class);
        verify(channel, Mockito.times(3)).createMessage(request.capture());
        assertEquals(1, request.getAllValues().stream().map(attempt -> attempt.nonce().get()).distinct().count());
    }

    @Test
    void send_givesUpWithTheConnectionFailureOnceTheRetriesAreSpent() {
        RestChannel channel = mockRestChannel();
        when(channel.createMessage(any(MessageCreateRequest.class)))
                .thenReturn(Mono.error(new IOException("Connection reset by peer")));

        var failure = assertThrows(CompletionException.class,
                () -> adapter.send("123", "hello").await().atMost(Duration.ofSeconds(10)));

        assertInstanceOf(IOException.class, failure.getCause());
        verify(channel, Mockito.times(4)).createMessage(any(MessageCreateRequest.class));
    }

    @Test
    void sendCard_postsTheCardAsComponentsV2AndReturnsTheMessageId() {
        RestChannel channel = mockRestChannel();
        when(channel.createMessage(any(MessageCreateRequest.class))).thenReturn(Mono.just(messageData("991")));

        assertEquals(Optional.of("991"), adapter.sendCard("123", approval("req-1")).await().atMost(Duration.ofSeconds(3)));

        var request = ArgumentCaptor.forClass(MessageCreateRequest.class);
        verify(channel).createMessage(request.capture());
        assertEquals(DiscordCardMessages.COMPONENTS_V2_FLAG, request.getValue().flags().get());
    }

    @Test
    void sendCard_retriesAConnectionResetWithTheSameNonce() {
        RestChannel channel = mockRestChannel();
        when(channel.createMessage(any(MessageCreateRequest.class)))
                .thenReturn(Mono.error(new IOException("Connection reset by peer")), Mono.just(messageData("991")));

        assertEquals(Optional.of("991"), adapter.sendCard("123", approval("req-1")).await().atMost(Duration.ofSeconds(5)));

        var request = ArgumentCaptor.forClass(MessageCreateRequest.class);
        verify(channel, Mockito.times(2)).createMessage(request.capture());
        assertEquals(request.getAllValues().getFirst().nonce(), request.getAllValues().getLast().nonce());
        assertTrue(request.getAllValues().getLast().enforceNonce().get());
    }

    @Test
    void sendCard_titleUsesTheUploadedApplicationEmojiForItsMark() {
        when(config.applicationId()).thenReturn(Optional.of("4242"));
        GatewayDiscordClient gateway = mockGateway();
        RestClient rest = Mockito.mock(RestClient.class);
        RestChannel channel = Mockito.mock(RestChannel.class);
        EmojiService emojis = Mockito.mock(EmojiService.class);
        when(gateway.getRestClient()).thenReturn(rest);
        when(rest.getChannelById(Snowflake.of("123"))).thenReturn(channel);
        when(rest.getEmojiService()).thenReturn(emojis);
        when(emojis.getApplicationEmojis(4242L)).thenReturn(Mono.just(ApplicationEmojiDataList.builder()
                .items(List.of(EmojiData.builder().id(555L).name("qlawkus_needs_you").build(),
                        EmojiData.builder().id(556L).name("qlawkus_working").build(),
                        EmojiData.builder().id(557L).name("qlawkus_done").build(),
                        EmojiData.builder().id(558L).name("qlawkus_failed").build(),
                        EmojiData.builder().id(559L).name("qlawkus_waiting").build()))
                .build()));
        adapter.connect(Mono.just(gateway));
        verify(emojis, timeout(5000)).getApplicationEmojis(4242L);
        when(channel.createMessage(any(MessageCreateRequest.class))).thenReturn(Mono.just(messageData("991")));

        adapter.sendCard("123", approval("req-1")).await().atMost(Duration.ofSeconds(3));

        var request = ArgumentCaptor.forClass(MessageCreateRequest.class);
        verify(channel).createMessage(request.capture());
        String title = request.getValue().components().get().getFirst().components().get().getFirst().content().get();
        assertTrue(title.startsWith("<:qlawkus_needs_you:555> **Approval needed**"), title);
    }

    @Test
    void sendCard_fallsBackToAnEmbedWhenDiscordRefusesComponentsV2() {
        RestChannel channel = mockRestChannel();
        ClientException refusal400 = clientRefusal(400);
        when(channel.createMessage(any(MessageCreateRequest.class)))
                .thenReturn(Mono.error(refusal400), Mono.just(messageData("992")));

        assertEquals(Optional.of("992"), adapter.sendCard("123", approval("req-1")).await().atMost(Duration.ofSeconds(3)));

        var request = ArgumentCaptor.forClass(MessageCreateRequest.class);
        verify(channel, Mockito.times(2)).createMessage(request.capture());
        MessageCreateRequest embed = request.getAllValues().getLast();
        assertTrue(embed.flags().isAbsent());
        assertTrue(embed.embeds().isPresent());
    }

    @Test
    void sendCard_fallsBackToPlainTextWhenDiscordRefusesTheEmbedToo() {
        RestChannel channel = mockRestChannel();
        ClientException refusal400 = clientRefusal(400);
        when(channel.createMessage(any(MessageCreateRequest.class)))
                .thenReturn(Mono.error(refusal400), Mono.error(refusal400), Mono.just(messageData("993")));

        assertEquals(Optional.of("993"), adapter.sendCard("123", approval("req-1")).await().atMost(Duration.ofSeconds(3)));

        var request = ArgumentCaptor.forClass(MessageCreateRequest.class);
        verify(channel, Mockito.times(3)).createMessage(request.capture());
        MessageCreateRequest text = request.getAllValues().getLast();
        assertEquals(DiscordCardMessages.SUPPRESS_EMBEDS_FLAG, text.flags().get());
        assertTrue(text.embeds().isAbsent());
        assertTrue(text.content().get().contains("Approval needed"));
        assertTrue(text.allowedMentions().get().parse().get().isEmpty());
    }

    @Test
    void sendCard_skipsTheEmbedAndSendsTextWhenDiscordFailsForAnotherReason() {
        RestChannel channel = mockRestChannel();
        ClientException refusal403 = clientRefusal(403);
        when(channel.createMessage(any(MessageCreateRequest.class)))
                .thenReturn(Mono.error(refusal403), Mono.just(messageData("994")));

        assertEquals(Optional.of("994"), adapter.sendCard("123", approval("req-1")).await().atMost(Duration.ofSeconds(3)));

        var request = ArgumentCaptor.forClass(MessageCreateRequest.class);
        verify(channel, Mockito.times(2)).createMessage(request.capture());
        assertEquals(DiscordCardMessages.SUPPRESS_EMBEDS_FLAG, request.getAllValues().getLast().flags().get());
        assertTrue(request.getAllValues().getLast().content().isPresent());
    }

    @Test
    void updateCard_editsTheOriginalMessageInPlace() {
        RestChannel channel = mockRestChannel();
        RestMessage message = Mockito.mock(RestMessage.class);
        when(channel.getRestMessage(Snowflake.of("991"))).thenReturn(message);
        when(message.edit(any(MessageEditRequest.class))).thenReturn(Mono.just(messageData("991")));

        assertEquals(Optional.of("991"),
                adapter.updateCard("123", "991", approval("req-1")).await().atMost(Duration.ofSeconds(3)));

        verify(message).edit(any(MessageEditRequest.class));
        verify(channel, Mockito.never()).createMessage(any(MessageCreateRequest.class));
    }

    @Test
    void updateCard_fallsBackToAnEmbedEditWhenDiscordRefusesComponentsV2() {
        RestChannel channel = mockRestChannel();
        RestMessage message = Mockito.mock(RestMessage.class);
        when(channel.getRestMessage(Snowflake.of("991"))).thenReturn(message);
        ClientException refusal400 = clientRefusal(400);
        when(message.edit(any(MessageEditRequest.class)))
                .thenReturn(Mono.error(refusal400), Mono.just(messageData("991")));

        adapter.updateCard("123", "991", approval("req-1")).await().atMost(Duration.ofSeconds(3));

        var edit = ArgumentCaptor.forClass(MessageEditRequest.class);
        verify(message, Mockito.times(2)).edit(edit.capture());
        assertTrue(edit.getAllValues().getLast().embeds().get().isPresent());
    }

    @Test
    void updateCard_sendsANewCardWhenTheOriginalMessageIsGone() {
        RestChannel channel = mockRestChannel();
        RestMessage message = Mockito.mock(RestMessage.class);
        when(channel.getRestMessage(Snowflake.of("991"))).thenReturn(message);
        ClientException gone = clientRefusal(404);
        when(message.edit(any(MessageEditRequest.class))).thenReturn(Mono.error(gone));
        when(channel.createMessage(any(MessageCreateRequest.class))).thenReturn(Mono.just(messageData("993")));

        assertEquals(Optional.of("993"),
                adapter.updateCard("123", "991", approval("req-1")).await().atMost(Duration.ofSeconds(3)));
    }

    @Test
    void sendFile_retriesAConnectionResetWithAFreshReadableBody() throws IOException {
        var gateway = mockGateway();
        MessageChannel channel = Mockito.mock(MessageChannel.class);
        when(gateway.getChannelById(Snowflake.of("123"))).thenReturn(Mono.just(channel));
        when(channel.createMessage(any(MessageCreateSpec.class)))
                .thenReturn(Mono.error(new IOException("Connection reset by peer")),
                        Mono.just(Mockito.mock(Message.class)));
        byte[] report = "item,count\nbooks,2\n".getBytes(StandardCharsets.UTF_8);
        adapter.connect(Mono.just(gateway));

        adapter.sendFile("123", "report.csv", "text/csv", report).await().atMost(Duration.ofSeconds(5));

        var spec = ArgumentCaptor.forClass(MessageCreateSpec.class);
        verify(channel, Mockito.times(2)).createMessage(spec.capture());
        try (var stream = spec.getAllValues().getLast().files().getFirst().inputStream()) {
            assertArrayEquals(report, stream.readAllBytes());
        }
    }

    @Test
    void send_treatsAnEmptyAcknowledgementAsAFailure() {
        RestChannel channel = mockRestChannel();
        when(channel.createMessage(any(MessageCreateRequest.class))).thenReturn(Mono.empty());

        assertThrows(IllegalStateException.class, () -> adapter.send("123", "hello").await().indefinitely());
        verify(channel).createMessage(any(MessageCreateRequest.class));
    }

    private RestChannel mockRestChannel() {
        var gateway = mockGateway();
        RestClient rest = Mockito.mock(RestClient.class);
        RestChannel channel = Mockito.mock(RestChannel.class);
        when(gateway.getRestClient()).thenReturn(rest);
        when(rest.getChannelById(Snowflake.of("123"))).thenReturn(channel);
        adapter.connect(Mono.just(gateway));
        return channel;
    }

    /** Answers by method name rather than stubbing, so it can be built inside another stubbing's arguments. */
    private static MessageData messageData(String id) {
        return Mockito.mock(MessageData.class, invocation -> "id".equals(invocation.getMethod().getName())
                ? Id.of(id) : null);
    }

    private static ClientException clientRefusal(int status) {
        ClientRequest request = Mockito.mock(ClientRequest.class, invocation -> switch (invocation.getMethod().getName()) {
            case "getMethod" -> HttpMethod.POST;
            case "getUrl" -> "https://discord.com/api/channels/123/messages";
            default -> null;
        });
        HttpClientResponse response = Mockito.mock(HttpClientResponse.class, invocation ->
                "status".equals(invocation.getMethod().getName()) ? HttpResponseStatus.valueOf(status) : null);
        return new ClientException(request, response, new ErrorResponse());
    }

    @Test
    void sendsAFileToTheSuppliedChannelAndRequiresAcknowledgement() throws IOException {
        var gateway = mockGateway();
        MessageChannel channel = Mockito.mock(MessageChannel.class);
        when(gateway.getChannelById(Snowflake.of("123"))).thenReturn(Mono.just(channel));
        when(channel.createMessage(any(MessageCreateSpec.class)))
                .thenReturn(Mono.just(Mockito.mock(Message.class)), Mono.empty());
        byte[] report = "item,count\nbooks,2\n".getBytes(StandardCharsets.UTF_8);

        adapter.connect(Mono.just(gateway));
        adapter.sendFile("123", "report.csv", "text/csv", report).await().indefinitely();
        var request = ArgumentCaptor.forClass(MessageCreateSpec.class);
        verify(channel).createMessage(request.capture());
        var attachment = request.getValue().files().getFirst();
        assertEquals("report.csv", attachment.name());
        try (var stream = attachment.inputStream()) {
            assertArrayEquals(report, stream.readAllBytes());
        }
        assertThrows(IllegalStateException.class,
                () -> adapter.sendFile("123", "report.csv", "text/csv", report).await().indefinitely());
    }

    @Test
    void guildMessage_followsRespondToAllMessages() {
        respondToMessages(false, true);

        assertFalse(adapter.isEnabledForChannel(event(Snowflake.of(1L))));

        respondToMessages(true, true);

        assertTrue(adapter.isEnabledForChannel(event(Snowflake.of(1L))));
    }

    /** Quieting the bot in guild channels must not silence the owner's DM - they are separate knobs. */
    @Test
    void directMessage_survivesRespondToAllMessagesBeingOff() {
        respondToMessages(false, true);

        assertTrue(adapter.isEnabledForChannel(event(null)));
    }

    @Test
    void directMessage_isSilencedOnlyByItsOwnToggle() {
        respondToMessages(true, false);

        assertFalse(adapter.isEnabledForChannel(event(null)));
    }

    /**
     * The attachment name is what Discord shows and what the voice note is played back as, so it has
     * to survive the spec building. discord4j 3.3 dropped {@code addFile(String, InputStream)} in
     * favour of a three-argument overload that takes a description between the name and the stream,
     * which makes an off-by-one in the argument list compile cleanly and silently rename the file.
     */
    @Test
    void voiceMessage_attachesTheAudioUnderTheGivenFilename() throws IOException {
        byte[] audio = "ogg-bytes".getBytes(StandardCharsets.UTF_8);

        MessageCreateSpec spec = DiscordProviderAdapter.voiceMessage(audio, "reply.ogg");

        List<MessageCreateFields.File> files = spec.files();
        assertEquals(1, files.size());
        assertEquals("reply.ogg", files.get(0).name());
        try (InputStream content = files.get(0).inputStream()) {
            assertArrayEquals(audio, content.readAllBytes());
        }
    }

    @Test
    void aRejectedDiscordCallNamesTheHttpStatusAndDiscordsErrorCode() {
        ClientRequest request = Mockito.mock(ClientRequest.class);
        when(request.getMethod()).thenReturn(HttpMethod.POST);
        when(request.getUrl()).thenReturn("https://discord.com/api/channels/1/messages");
        HttpClientResponse response = Mockito.mock(HttpClientResponse.class);
        when(response.status()).thenReturn(HttpResponseStatus.FORBIDDEN);
        ErrorResponse body = new ErrorResponse();
        body.anySetter("code", 50013);
        body.anySetter("message", "Missing Permissions");
        Throwable failure = new IllegalStateException(new ClientException(request, response, body));

        Optional<DeliveryFailure> detail = adapter.deliveryFailure(failure);

        assertEquals(new DeliveryFailure(403, "50013"), detail.orElseThrow());
    }

    @Test
    void aFailureOutsideDiscordHasNoDiscordDetail() {
        assertTrue(adapter.deliveryFailure(new IllegalStateException("Discord Gateway not connected")).isEmpty());
    }

    private void respondToMessages(boolean respondToAll, boolean respondToDirect) {
        when(config.respondToAllMessages()).thenReturn(respondToAll);
        when(config.respondToDirectMessages()).thenReturn(respondToDirect);
    }

    /** A {@code null} guild id is how Discord models a DM: no guild, just the two participants. */
    private MessageCreateEvent event(Snowflake guildId) {
        MessageCreateEvent event = Mockito.mock(MessageCreateEvent.class);
        when(event.getGuildId()).thenReturn(Optional.ofNullable(guildId));
        return event;
    }

    private static MessageCard approval(String requestId) {
        return MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU, "Approval needed")
                .line(new OwnedText("Approve?"))
                .action(new CardAction("Approve", ApprovalCards.approvePayload(requestId), "/approve " + requestId,
                        CardTone.POSITIVE))
                .action(new CardAction("Deny", ApprovalCards.denyPayload(requestId), "/deny " + requestId,
                        CardTone.NEGATIVE))
                .build();
    }

    @Test
    void declaresTheCapabilitiesThisAdapterHasToday() {
        ChannelCapabilities expected = ChannelCapabilities.of(2000, Feature.NATIVE_THREADS, Feature.BUTTONS, Feature.PERMISSION_BUTTONS, Feature.COMMAND_MENU, Feature.MESSAGE_EDITING);

        assertEquals(expected, adapter.capabilities());
    }
}
