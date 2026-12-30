package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.PreModelHandlers;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * A pasted callback address in chat is claimed by the pre-model seam, so it never reaches the model, and
 * answered with the outcome only. The seam is the real {@link PreModelHandlers}, which every chat entry
 * point asks first.
 */
@QuarkusTest
@ConnectWireMock
class GooglePasteHandlerTest {

    private static final String CALLBACK = "http://localhost:8742/api/google/oauth/callback";
    private static final String PLANTED_CODE = "4/0AQSTgQE-planted-authorization-code";

    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot("conversation-1", "telegram",
            "42");

    WireMock wiremock;

    @Inject
    PreModelHandlers preModel;

    @Inject
    GoogleAuthorizationUrls urls;

    @Inject
    @QlawTool
    GoogleAuthTool authTool;

    @BeforeEach
    void stubTheTokenEndpoint() {
        wiremock.resetToDefaultMappings();
        wiremock.resetRequests();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/token")).willReturn(WireMock.okJson(
                "{\"access_token\":\"at\",\"refresh_token\":\"rt\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));
    }

    private String state() {
        return new ConsentQuery(urls.issue(null, null, null)).get("state");
    }

    private int exchanges() {
        return wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/token"))).size();
    }

    @Test
    void aPastedCallbackAddressIsClaimed() {
        assertTrue(preModel.claims("here: " + CALLBACK + "?code=" + PLANTED_CODE + "&state=s"));
    }

    @Test
    void aMessageWithoutACallbackAddressIsLeftForTheModel() {
        assertFalse(preModel.claims("list my emails"));
        assertFalse(preModel.claims("is " + CALLBACK + " the right redirect?"));
        assertFalse(preModel.claims("see https://example.com/x?code=" + PLANTED_CODE + "&state=s"));
    }

    @Test
    void aValidAddressAuthorizesAndTheReplyNamesNoCode() {
        String reply = preModel.handle(CALLBACK + "?state=" + state() + "&code=" + PLANTED_CODE, ORIGIN);

        assertTrue(reply.startsWith("Google is authorized."), reply);
        assertFalse(reply.contains(PLANTED_CODE), reply);
        assertTrue(exchanges() == 1);
    }

    @Test
    void anUnknownStateIsRefusedInChatWithNoExchangeAndNoCodeInTheReply() {
        String reply = preModel.handle(CALLBACK + "?state=never-issued&code=" + PLANTED_CODE, ORIGIN);

        assertTrue(reply.contains("expired or was already used"), reply);
        assertFalse(reply.contains(PLANTED_CODE), reply);
        assertTrue(exchanges() == 0);
    }

    @Test
    void aReusedAddressIsRefusedTheSecondTime() {
        String address = CALLBACK + "?state=" + state() + "&code=" + PLANTED_CODE;

        preModel.handle(address, ORIGIN);
        String second = preModel.handle(address, ORIGIN);

        assertTrue(second.contains("expired or was already used"), second);
        assertTrue(exchanges() == 1);
    }

    @Test
    void anAddressWithoutACodeIsRefusedInChat() {
        String reply = preModel.handle(CALLBACK + "?state=" + state(), ORIGIN);

        assertTrue(reply.contains("code"), reply);
        assertTrue(exchanges() == 0);
    }

    @Test
    void thePastedCodeNeverReachesALogLine() {
        try (CapturedLogs logs = new CapturedLogs()) {
            preModel.handle(CALLBACK + "?state=" + state() + "&code=" + PLANTED_CODE, ORIGIN);
            preModel.handle(CALLBACK + "?state=never-issued&code=" + PLANTED_CODE, ORIGIN);

            assertFalse(logs.text().contains(PLANTED_CODE), () -> "the code reached the logs:\n" + logs.text());
        }
    }

    @Test
    void theAuthorizationMessageTellsTheOwnerToPasteTheAddressWhenThePageDoesNotLoad() {
        String reply = authTool.startGoogleAuthorization();

        assertTrue(reply.contains("page does not load"), reply);
        assertTrue(reply.contains("paste"), reply);
    }
}
