package dev.omatheusmesmo.qlawkus.messaging.whatsapp;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.MessagingResponse;
import io.quarkus.test.InjectMock;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@QuarkusTest
@TestProfile(WhatsAppWebhookHttpTest.SecretProfile.class)
class WhatsAppWebhookHttpTest {

    private static final String TEST_SECRET = "http-test-whatsapp-secret";

    public static class SecretProfile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.messaging.whatsapp.app-secret", TEST_SECRET);
        }
    }

    @TestHTTPResource("/api/webhook/whatsapp")
    URI webhookUri;

    @InjectMock
    WhatsAppProviderAdapter adapter;

    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void setUp() {
        when(adapter.mapEvent(any())).thenAnswer(invocation -> {
            WhatsAppEvent.Message msg = invocation.getArgument(0);
            String body = msg.text() != null ? msg.text().body() : "";
            return new MessagingMessage("whatsapp", msg.from(), msg.from(), body, Optional.empty());
        });
        when(adapter.receive(any())).thenReturn(Uni.createFrom().item(new MessagingResponse("5511999999999", "")));
        when(adapter.handleButtonReply(any())).thenReturn(Uni.createFrom().voidItem());
    }

    @Test
    void validSignatureWithNonCanonicalJsonWhitespaceDispatchesTextMessage() throws Exception {
        byte[] rawBody = (
                "{\n"
                        + "  \"entry\" : [  {\n"
                        + "    \"changes\" : [ {\n"
                        + "      \"value\" : {\n"
                        + "        \"messages\" : [ {\n"
                        + "          \"text\" : { \"body\" : \"hello   whatsapp\" },\n"
                        + "          \"type\" : \"text\",\n"
                        + "          \"from\" : \"5511999999999\",\n"
                        + "          \"id\" : \"msg-raw-1\"\n"
                        + "        } ],\n"
                        + "        \"messaging_product\" : \"whatsapp\"\n"
                        + "      },\n"
                        + "      \"field\" : \"messages\"\n"
                        + "    } ],\n"
                        + "    \"id\" : \"entry-1\"\n"
                        + "  } ],\n"
                        + "  \"object\" : \"whatsapp_business_account\"\n"
                        + "}\n")
                .getBytes(StandardCharsets.UTF_8);

        HttpResponse<String> response = post(rawBody, "sha256=" + hmacHex(TEST_SECRET, rawBody));

        assertEquals(200, response.statusCode());
        verify(adapter, timeout(2_000)).receive(argThat(message ->
                "5511999999999".equals(message.userId()) && "hello   whatsapp".equals(message.text())));
    }

    @Test
    void validUppercaseHexSignatureDispatchesInteractiveButtonReply() throws Exception {
        byte[] rawBody = """
                {
                  "object": "whatsapp_business_account",
                  "entry": [{
                    "id": "entry-1",
                    "changes": [{
                      "field": "messages",
                      "value": {
                        "messaging_product": "whatsapp",
                        "messages": [{
                          "id": "msg-btn-1",
                          "from": "5511999999999",
                          "type": "interactive",
                          "interactive": {
                            "type": "button_reply",
                            "button_reply": {"id": "qa:approve:0123456789abcdef0123456789abcdef", "title": "Approve"}
                          }
                        }]
                      }
                    }]
                  }]
                }
                """.getBytes(StandardCharsets.UTF_8);

        String sig = "sha256=" + hmacHex(TEST_SECRET, rawBody).toUpperCase(Locale.ROOT);
        HttpResponse<String> response = post(rawBody, sig);

        assertEquals(200, response.statusCode());
        verify(adapter, timeout(2_000)).handleButtonReply(argThat(message ->
                "msg-btn-1".equals(message.id())
                        && "qa:approve:0123456789abcdef0123456789abcdef"
                        .equals(message.interactive().replyId().orElse(""))));
    }

    @Test
    void missingSignatureReturns401WithoutCallingAdapter() throws Exception {
        byte[] rawBody = "{\"object\":\"whatsapp_business_account\",\"entry\":[]}".getBytes(StandardCharsets.UTF_8);

        HttpResponse<String> response = post(rawBody, null);

        assertEquals(401, response.statusCode());
        verifyNoInteractions(adapter);
    }

    @Test
    void wrongSignatureReturns401WithoutCallingAdapter() throws Exception {
        byte[] rawBody = "{\"object\":\"whatsapp_business_account\",\"entry\":[]}".getBytes(StandardCharsets.UTF_8);

        HttpResponse<String> response = post(rawBody, "sha256=" + hmacHex("other-secret", rawBody));

        assertEquals(401, response.statusCode());
        verifyNoInteractions(adapter);
    }

    @Test
    void tamperedBodyByteReturns401WithoutCallingAdapter() throws Exception {
        byte[] signedBody = "{\"object\":\"whatsapp_business_account\",\"entry\":[]}".getBytes(StandardCharsets.UTF_8);
        String sig = "sha256=" + hmacHex(TEST_SECRET, signedBody);
        byte[] tampered = "{\"object\":\"whatsapp_business_account\",\"entry\":[ ]}".getBytes(StandardCharsets.UTF_8);

        HttpResponse<String> response = post(tampered, sig);

        assertEquals(401, response.statusCode());
        verifyNoInteractions(adapter);
    }

    @Test
    void sha1PrefixAndMalformedHexReturn401WithoutCallingAdapter() throws Exception {
        byte[] rawBody = "{\"object\":\"whatsapp_business_account\",\"entry\":[]}".getBytes(StandardCharsets.UTF_8);
        String validHex = hmacHex(TEST_SECRET, rawBody);

        assertEquals(401, post(rawBody, "sha1=" + validHex).statusCode());
        assertEquals(401, post(rawBody, "sha256=" + "z".repeat(64)).statusCode());
        assertEquals(401, post(rawBody, "sha256=" + validHex.substring(0, 62)).statusCode());
        verifyNoInteractions(adapter);
    }

    @Test
    void signedEmptyBodyReturns200WithoutCallingAdapter() throws Exception {
        byte[] empty = new byte[0];

        HttpResponse<String> response = post(empty, "sha256=" + hmacHex(TEST_SECRET, empty));

        assertEquals(200, response.statusCode());
        verifyNoInteractions(adapter);
    }

    @Test
    void signedInvalidJsonReturns400WithoutCallingAdapter() throws Exception {
        byte[] invalidJson = "{broken".getBytes(StandardCharsets.UTF_8);

        HttpResponse<String> response = post(invalidJson, "sha256=" + hmacHex(TEST_SECRET, invalidJson));

        assertEquals(400, response.statusCode());
        verifyNoInteractions(adapter);
    }

    @Test
    void getVerifyWorksWithoutSignature() throws Exception {
        URI verifyUri = URI.create(webhookUri + "?hub.mode=subscribe&hub.verify_token=test-verify-token&hub.challenge=chal-42");
        HttpRequest request = HttpRequest.newBuilder(verifyUri).GET().build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode());
        assertEquals("chal-42", response.body());
    }

    @Test
    void getVerifyEchoesTheChallengeAsPlainText() throws Exception {
        URI verifyUri = URI.create(webhookUri
                + "?hub.mode=subscribe&hub.verify_token=test-verify-token&hub.challenge=%3Cb%3Echal%3C%2Fb%3E");
        HttpRequest request = HttpRequest.newBuilder(verifyUri).GET().build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode());
        assertEquals("<b>chal</b>", response.body());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("text/plain"));
    }

    private HttpResponse<String> post(byte[] rawBody, String signatureHeader) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(webhookUri)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(rawBody));
        if (signatureHeader != null) {
            builder.header("X-Hub-Signature-256", signatureHeader);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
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
}
