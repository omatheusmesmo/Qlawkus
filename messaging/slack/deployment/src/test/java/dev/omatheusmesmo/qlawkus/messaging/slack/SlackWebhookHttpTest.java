package dev.omatheusmesmo.qlawkus.messaging.slack;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.smallrye.mutiny.Uni;

/**
 * The two endpoints over real HTTP, so what Slack sends reaches them intact: a body with non-ASCII text that is
 * signed as bytes, and an interactivity form larger than the default form attribute limit.
 */
@QuarkusTest
@TestProfile(SlackSigningProfile.class)
class SlackWebhookHttpTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";

    @InjectMock
    SlackProviderAdapter adapter;

    @BeforeEach
    void stubAdapter() {
        when(adapter.mapEvent(any())).thenReturn(MessagingMessage.text("slack", "C1", "U1", "hello"));
        when(adapter.receive(any())).thenReturn(Uni.createFrom().nullItem());
        when(adapter.handlePress(any())).thenReturn(Uni.createFrom().voidItem());
    }

    @Test
    void aSignedEventWithAccentsAndAnEmojiIsReadAsSigned() {
        String body = "{\"type\":\"event_callback\",\"event\":{\"type\":\"message\",\"user\":\"U1\","
                + "\"text\":\"ol\u00e1, aprova isto \ud83d\udc4d\",\"channel\":\"C1\",\"ts\":\"1.1\"}}";
        String timestamp = String.valueOf(Instant.now().getEpochSecond());

        given().header("X-Slack-Request-Timestamp", timestamp)
                .header("X-Slack-Signature", SlackSignature.sign(SlackSigningProfile.SECRET, timestamp, body))
                .contentType("application/json; charset=utf-8")
                .body(body.getBytes(StandardCharsets.UTF_8))
                .post("/api/webhook/slack")
                .then().statusCode(200);

        ArgumentCaptor<SlackEvent.InnerEvent> read = ArgumentCaptor.forClass(SlackEvent.InnerEvent.class);
        verify(adapter, timeout(2_000)).mapEvent(read.capture());
        assertEquals("ol\u00e1, aprova isto \ud83d\udc4d", read.getValue().text());
    }

    @Test
    void anUnsignedEventIsRefusedOverHttp() {
        given().contentType("application/json")
                .body("{\"type\":\"event_callback\"}")
                .post("/api/webhook/slack")
                .then().statusCode(401);
    }

    @Test
    void aLargeSignedButtonPressReachesTheAdapterIntact() {
        String payload = "{\"type\":\"block_actions\",\"user\":{\"id\":\"U1\"},\"channel\":{\"id\":\"C1\"},"
                + "\"message\":{\"text\":\"" + "x".repeat(6_000) + "\"},"
                + "\"actions\":[{\"action_id\":\"qa:approve:" + ID + "\",\"value\":\"qa:approve:" + ID + "\"}]}";
        String body = "payload=" + URLEncoder.encode(payload, StandardCharsets.UTF_8);
        String timestamp = String.valueOf(Instant.now().getEpochSecond());

        given().header("X-Slack-Request-Timestamp", timestamp)
                .header("X-Slack-Signature", SlackSignature.sign(SlackSigningProfile.SECRET, timestamp, body))
                .contentType("application/x-www-form-urlencoded")
                .body(body)
                .post("/api/webhook/slack/interactivity")
                .then().statusCode(200);

        verify(adapter, timeout(2_000)).handlePress(argThat(press -> "U1".equals(press.user().id())
                && "C1".equals(press.channel().id())
                && ("qa:approve:" + ID).equals(press.actions().get(0).value())));
    }

    @Test
    void anUnsignedButtonPressIsRefusedOverHttp() {
        given().contentType("application/x-www-form-urlencoded")
                .body("payload=%7B%7D")
                .post("/api/webhook/slack/interactivity")
                .then().statusCode(401);
    }
}
