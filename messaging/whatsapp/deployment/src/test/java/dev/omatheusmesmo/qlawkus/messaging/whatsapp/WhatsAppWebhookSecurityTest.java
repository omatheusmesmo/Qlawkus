package dev.omatheusmesmo.qlawkus.messaging.whatsapp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.MessagingResponse;
import io.smallrye.mutiny.Uni;
import tools.jackson.databind.json.JsonMapper;

class WhatsAppWebhookSecurityTest {

    private static final String SECRET = "test-whatsapp-app-secret";
    private static final String VERIFY_TOKEN = "test-verify-token";

    private final WhatsAppConfig config = mock(WhatsAppConfig.class);
    private final WhatsAppProviderAdapter adapter = mock(WhatsAppProviderAdapter.class);
    private final WhatsAppWebhookResource resource = new WhatsAppWebhookResource(adapter, config,
            JsonMapper.builder().build());

    @BeforeEach
    void setUp() {
        when(config.verifyToken()).thenReturn(VERIFY_TOKEN);
        when(adapter.mapEvent(any())).thenAnswer(invocation -> {
            WhatsAppEvent.Message msg = invocation.getArgument(0);
            String body = msg.text() != null ? msg.text().body() : "";
            return new MessagingMessage("whatsapp", msg.from(), msg.from(), body, Optional.empty());
        });
        when(adapter.receive(any())).thenReturn(Uni.createFrom().item(new MessagingResponse("5511999999999", "")));
        when(adapter.handleButtonReply(any())).thenReturn(Uni.createFrom().voidItem());
    }

    @Test
    void rejectsWhenAppSecretIsEmptyOrBlank() {
        byte[] payload = textPayload("hello").getBytes(StandardCharsets.UTF_8);

        when(config.appSecret()).thenReturn(Optional.empty());
        assertEquals(401, status("sha256=" + hmacHex(SECRET, payload), payload));

        when(config.appSecret()).thenReturn(Optional.of(""));
        assertEquals(401, status("sha256=" + hmacHex(SECRET, payload), payload));

        when(config.appSecret()).thenReturn(Optional.of("   \t\n"));
        assertEquals(401, status("sha256=" + hmacHex(SECRET, payload), payload));

        verifyNoInteractions(adapter);
    }

    @Test
    void aReactionReachesTheAdapterAsAReactionAndNotAsAnEmptyMessage() {
        when(config.appSecret()).thenReturn(Optional.of(SECRET));
        when(adapter.handleReaction(any())).thenReturn(Uni.createFrom().voidItem());
        byte[] payload = """
                {"object":"whatsapp_business_account","entry":[{"id":"1","changes":[{"field":"messages","value":{
                 "messages":[{"id":"msg-9","from":"5511999999999","type":"reaction",
                  "reaction":{"message_id":"wamid.1","emoji":"\uD83D\uDC4D"}}]}}]}]}
                """.getBytes(StandardCharsets.UTF_8);

        assertEquals(200, status("sha256=" + hmacHex(SECRET, payload), payload));

        verify(adapter, timeout(2_000)).handleReaction(new WhatsAppEvent.Message("msg-9", "5511999999999", "reaction",
                null, null, null, new WhatsAppEvent.Reaction("wamid.1", "\uD83D\uDC4D")));
        verify(adapter, never()).receive(any());
    }

    @Test
    void rejectsMissingWrongPrefixWrongLengthAndNonHexSignatures() {
        when(config.appSecret()).thenReturn(Optional.of(SECRET));
        byte[] payload = textPayload("hello").getBytes(StandardCharsets.UTF_8);
        String validHex = hmacHex(SECRET, payload);

        assertEquals(401, status(null, payload));
        assertEquals(401, status("", payload));
        assertEquals(401, status("sha1=" + validHex, payload));
        assertEquals(401, status("SHA256=" + validHex, payload));
        assertEquals(401, status(validHex, payload));
        assertEquals(401, status("sha256=" + validHex.substring(0, 63), payload));
        assertEquals(401, status("sha256=" + validHex + "0", payload));
        assertEquals(401, status("sha256=" + "g".repeat(64), payload));

        verifyNoInteractions(adapter);
    }

    @Test
    void rejectsWrongSignatureAndTamperedBody() {
        when(config.appSecret()).thenReturn(Optional.of(SECRET));
        byte[] payload = textPayload("hello").getBytes(StandardCharsets.UTF_8);
        String validSignature = "sha256=" + hmacHex(SECRET, payload);
        String wrongSecretSignature = "sha256=" + hmacHex("wrong-secret", payload);

        byte[] tampered = payload.clone();
        tampered[tampered.length - 5] = 'X';

        assertEquals(401, status(wrongSecretSignature, payload));
        assertEquals(401, status(validSignature, tampered));

        verifyNoInteractions(adapter);
    }

    @Test
    void acceptsLowercaseAndUppercaseHexSignaturesAndDispatchesTextAndButtonReplies() {
        when(config.appSecret()).thenReturn(Optional.of(SECRET));
        byte[] textBody = textPayload("hello").getBytes(StandardCharsets.UTF_8);
        String lowerSig = "sha256=" + hmacHex(SECRET, textBody);
        assertEquals(200, status(lowerSig, textBody));
        verify(adapter).receive(any());

        byte[] interactiveBody = interactivePayload("qa:approve:0123456789abcdef0123456789abcdef")
                .getBytes(StandardCharsets.UTF_8);
        String upperSig = "sha256=" + hmacHex(SECRET, interactiveBody).toUpperCase(Locale.ROOT);
        assertEquals(200, status(upperSig, interactiveBody));
        verify(adapter).handleButtonReply(any());
    }

    @Test
    void acceptsValidSignatureOnEmptyOrNullBodyWithoutCallingAdapter() {
        when(config.appSecret()).thenReturn(Optional.of(SECRET));
        String emptySig = "sha256=" + hmacHex(SECRET, new byte[0]);

        assertEquals(200, status(emptySig, new byte[0]));
        assertEquals(200, status(emptySig, null));
        verifyNoInteractions(adapter);
    }

    @Test
    void returns400WhenSignedPayloadIsInvalidJson() {
        when(config.appSecret()).thenReturn(Optional.of(SECRET));
        byte[] invalidJson = "{not-json".getBytes(StandardCharsets.UTF_8);
        String sig = "sha256=" + hmacHex(SECRET, invalidJson);

        assertEquals(400, status(sig, invalidJson));
        verifyNoInteractions(adapter);
    }

    @Test
    void verifyEndpointRemainsUnchanged() {
        Response ok = resource.verify("subscribe", VERIFY_TOKEN, "challenge-123");
        assertEquals(200, ok.getStatus());
        assertEquals("challenge-123", ok.getEntity());

        Response forbidden = resource.verify("subscribe", "wrong", "challenge-123");
        assertEquals(403, forbidden.getStatus());
    }

    private int status(String signature, byte[] body) {
        return resource.webhook(signature, body).await().indefinitely().getStatus();
    }

    private static String hmacHex(String secret, byte[] payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(payload));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String textPayload(String text) {
        return """
                {
                  "object": "whatsapp_business_account",
                  "entry": [{
                    "id": "entry-1",
                    "changes": [{
                      "field": "messages",
                      "value": {
                        "messaging_product": "whatsapp",
                        "messages": [{
                          "id": "msg-1",
                          "from": "5511999999999",
                          "type": "text",
                          "text": {"body": "%s"}
                        }]
                      }
                    }]
                  }]
                }
                """.formatted(text);
    }

    private static String interactivePayload(String replyId) {
        return """
                {
                  "object": "whatsapp_business_account",
                  "entry": [{
                    "id": "entry-1",
                    "changes": [{
                      "field": "messages",
                      "value": {
                        "messaging_product": "whatsapp",
                        "messages": [{
                          "id": "msg-2",
                          "from": "5511999999999",
                          "type": "interactive",
                          "interactive": {
                            "type": "button_reply",
                            "button_reply": {"id": "%s", "title": "Approve"}
                          }
                        }]
                      }
                    }]
                  }]
                }
                """.formatted(replyId);
    }
}
