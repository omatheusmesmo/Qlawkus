package dev.omatheusmesmo.qlawkus.messaging.slack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import io.smallrye.mutiny.Uni;

class SlackWebhookSecurityTest {

    private static final String SECRET = "signing-secret";
    private static final Instant NOW = Instant.ofEpochSecond(1_700_000_000L);
    private static final String TIMESTAMP = "1700000000";
    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final String MESSAGE_EVENT = """
            {"type":"event_callback","event":{"type":"message","user":"U1","text":"/approve %s","channel":"C1","ts":"1.1"}}
            """.formatted(ID);
    private static final String PRESS = """
            {"type":"block_actions","user":{"id":"U1"},"channel":{"id":"C1"},
             "actions":[{"action_id":"qa:approve:%s","value":"qa:approve:%s"}]}
            """.formatted(ID, ID);

    private SlackWebhookResource resource;
    private SlackProviderAdapter adapter;
    private SlackConfig config;

    @BeforeEach
    void setUp() {
        adapter = mock(SlackProviderAdapter.class);
        config = mock(SlackConfig.class);
        resource = new SlackWebhookResource(adapter, config);
        resource.clock = Clock.fixed(NOW, ZoneOffset.UTC);
        when(config.signingSecret()).thenReturn(Optional.of(SECRET));
        when(adapter.mapEvent(any())).thenReturn(MessagingMessage.text("slack", "C1", "U1", "hello"));
        when(adapter.receive(any())).thenReturn(Uni.createFrom().nullItem());
        when(adapter.handlePress(any())).thenReturn(Uni.createFrom().voidItem());
    }

    @Test
    void anEventWithABadSignatureIsRefusedBeforeItIsParsedOrHandled() {
        int status = resource.webhook(TIMESTAMP, "v0=00", MESSAGE_EVENT).await().indefinitely().getStatus();

        assertEquals(401, status);
        verify(adapter, never()).receive(any());
    }

    @Test
    void anEventWithAStaleTimestampIsRefusedEvenWhenItWasSignedForThatTimestamp() {
        String stale = String.valueOf(NOW.getEpochSecond() - 600);
        String signature = SlackSignature.sign(SECRET, stale, MESSAGE_EVENT);

        assertEquals(401, resource.webhook(stale, signature, MESSAGE_EVENT).await().indefinitely().getStatus());
        verify(adapter, never()).receive(any());
    }

    @Test
    void aSignedEventIsHandled() {
        String signature = SlackSignature.sign(SECRET, TIMESTAMP, MESSAGE_EVENT);

        assertEquals(200, resource.webhook(TIMESTAMP, signature, MESSAGE_EVENT).await().indefinitely().getStatus());
        verify(adapter).receive(any());
    }

    @Test
    void aSignedReactionReachesTheAdapterAsAReactionAndNotAsAMessage() {
        String added = """
                {"type":"event_callback","event":{"type":"reaction_added","user":"U1","reaction":"+1",
                 "item":{"type":"message","channel":"C1","ts":"1.1"},"item_user":"U9","event_ts":"2.2"}}
                """;
        when(adapter.handleReaction(any())).thenReturn(Uni.createFrom().voidItem());

        assertEquals(401, resource.webhook(TIMESTAMP, "v0=00", added).await().indefinitely().getStatus());
        verify(adapter, never()).handleReaction(any());

        String signature = SlackSignature.sign(SECRET, TIMESTAMP, added);
        assertEquals(200, resource.webhook(TIMESTAMP, signature, added).await().indefinitely().getStatus());
        verify(adapter).handleReaction(new SlackEvent.InnerEvent("reaction_added", "U1", null, null, null, null, null,
                "+1", new SlackEvent.Item("message", "C1", "1.1")));

        String removed = added.replace("reaction_added", "reaction_removed");
        assertEquals(200, resource.webhook(TIMESTAMP, SlackSignature.sign(SECRET, TIMESTAMP, removed), removed)
                .await().indefinitely().getStatus());
        verify(adapter).handleReaction(argThat(event -> "reaction_removed".equals(event.type())));
        verify(adapter, never()).receive(any());
    }

    @Test
    void theUrlVerificationChallengeIsAlsoSignedWhenASecretIsSet() {
        String challenge = "{\"type\":\"url_verification\",\"challenge\":\"abc\"}";

        assertEquals(401, resource.webhook(TIMESTAMP, "v0=00", challenge).await().indefinitely().getStatus());
        String signature = SlackSignature.sign(SECRET, TIMESTAMP, challenge);
        assertEquals(200, resource.webhook(TIMESTAMP, signature, challenge).await().indefinitely().getStatus());
    }

    @Test
    void withoutASecretEventsKeepBeingAcceptedAsBefore() {
        when(config.signingSecret()).thenReturn(Optional.empty());

        assertEquals(200, resource.webhook(null, null, MESSAGE_EVENT).await().indefinitely().getStatus());
        verify(adapter).receive(any());
    }

    @Test
    void aButtonPressWithABadSignatureIsRefusedAndNeverReachesTheAdapter() {
        String body = form(PRESS);

        assertEquals(401, resource.interactivity(TIMESTAMP, "v0=00", body).await().indefinitely().getStatus());
        verify(adapter, never()).handlePress(any());
    }

    @Test
    void aStaleButtonPressIsRefused() {
        String stale = String.valueOf(NOW.getEpochSecond() - 600);
        String body = form(PRESS);

        assertEquals(401, resource.interactivity(stale, SlackSignature.sign(SECRET, stale, body), body)
                .await().indefinitely().getStatus());
        verify(adapter, never()).handlePress(any());
    }

    @Test
    void aSignedButtonPressIsHandledAndAcknowledgedAtOnce() {
        String body = form(PRESS);

        int status = resource.interactivity(TIMESTAMP, SlackSignature.sign(SECRET, TIMESTAMP, body), body)
                .await().indefinitely().getStatus();

        assertEquals(200, status);
        verify(adapter).handlePress(any());
    }

    @Test
    void withoutASecretNoButtonPressIsAcceptedEvenIfItCarriesASignature() {
        when(config.signingSecret()).thenReturn(Optional.empty());
        String body = form(PRESS);

        assertEquals(401, resource.interactivity(TIMESTAMP, SlackSignature.sign(SECRET, TIMESTAMP, body), body)
                .await().indefinitely().getStatus());
        verify(adapter, never()).handlePress(any());
    }

    @Test
    void aSignedBodyWithoutAPayloadIsAcknowledgedAndIgnored() {
        String body = "foo=bar";

        assertEquals(200, resource.interactivity(TIMESTAMP, SlackSignature.sign(SECRET, TIMESTAMP, body), body)
                .await().indefinitely().getStatus());
        verify(adapter, never()).handlePress(any());
    }

    private static String form(String payload) {
        return "payload=" + URLEncoder.encode(payload, StandardCharsets.UTF_8);
    }
}
