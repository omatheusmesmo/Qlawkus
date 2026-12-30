package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.regex.Pattern;

import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.PreModelHandlers;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/**
 * An address that cannot complete the authorization any more is answered with a link that can, so the
 * owner does not depend on the model asking for a new one instead of repeating the old one (#1424).
 */
@QuarkusTest
@ConnectWireMock
@TestProfile(VaultRenewalProfile.class)
class GoogleNewLinkTest {

    private static final String CALLBACK = "http://localhost:8742/api/google/oauth/callback";
    private static final String PASSPHRASE = "passphrase-renewal";
    private static final String PLANTED_CODE = "4/0AQSTgQE-planted-authorization-code";
    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot("conversation-1", "telegram",
            "42");
    private static final Pattern CONSENT_URL = Pattern.compile("https://accounts\\.google\\.com/\\S+");

    WireMock wiremock;

    @Inject
    PreModelHandlers preModel;

    @Inject
    GoogleAuthorizationUrls urls;

    @Inject
    CredentialVaultService vault;

    @Inject
    @QlawTool
    GoogleAuthTool authTool;

    @BeforeEach
    @Transactional
    void stubTheTokenEndpointAndForgetTheCredential() {
        GoogleCredential.deleteAll();
        wiremock.resetToDefaultMappings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/token")).willReturn(WireMock.okJson(
                "{\"access_token\":\"at\",\"refresh_token\":\"rt\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));
    }

    private String state() {
        return new ConsentQuery(urls.issue(null, null, null)).get("state");
    }

    private static Optional<String> newState(String reply) {
        return CONSENT_URL.matcher(reply).results().map(link -> new ConsentQuery(link.group()).get("state")).findFirst();
    }

    private static void store(boolean reauthorizationRequired) {
        QuarkusTransaction.requiringNew().run(() -> {
            GoogleCredential credential = new GoogleCredential();
            credential.provider = "google";
            credential.encryptedRefreshToken = new AesEncryptor(PASSPHRASE).encrypt("stored-refresh-token");
            credential.tokenType = "Bearer";
            credential.reauthorizationRequired = reauthorizationRequired;
            credential.persist();
        });
    }

    @Test
    void anExpiredAddressIsAnsweredWithANewLinkThatWorksForTheSameChat() {
        String reply = preModel.handle(CALLBACK + "?state=never-issued&code=" + PLANTED_CODE, ORIGIN);

        String state = newState(reply).orElseThrow(() -> new AssertionError(reply));
        assertTrue(reply.contains("ten minutes"), reply);
        String second = preModel.handle(CALLBACK + "?state=" + state + "&code=" + PLANTED_CODE, ORIGIN);
        assertEquals("Google is authorized. I am picking up your earlier request.", second);
        Awaitility.await().untilAsserted(() -> assertTrue(vault.hasUsableRefreshToken()));
    }

    @Test
    void aCodeGoogleRefusesIsAnsweredWithANewLink() {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/token"))
                .willReturn(WireMock.aResponse().withStatus(400).withBody("{\"error\":\"invalid_grant\"}")));

        String reply = preModel.handle(CALLBACK + "?state=" + state() + "&code=" + PLANTED_CODE, ORIGIN);

        assertTrue(newState(reply).isPresent(), reply);
    }

    @Test
    void aCredentialGoogleNoLongerRenewsGetsANewLinkToo() {
        store(true);

        String reply = preModel.handle(CALLBACK + "?state=never-issued&code=" + PLANTED_CODE, ORIGIN);

        assertTrue(newState(reply).isPresent(), reply);
    }

    @Test
    void anOldAddressIsAnsweredWithoutALinkWhileGoogleIsConnected() {
        store(false);

        String reply = preModel.handle(CALLBACK + "?state=never-issued&code=" + PLANTED_CODE, ORIGIN);

        assertTrue(newState(reply).isEmpty(), reply);
        assertTrue(reply.contains("already connected"), reply);
    }

    @Test
    void anOwnerWhoDeclinedIsNotSentAnotherLink() {
        String reply = preModel.handle(CALLBACK + "?state=" + state() + "&error=access_denied", ORIGIN);

        assertTrue(newState(reply).isEmpty(), reply);
    }

    @Test
    void theModelIsToldNeverToRepeatALink() {
        store(true);

        assertTrue(authTool.checkGoogleAuthorization().contains("never repeat"), authTool.checkGoogleAuthorization());
        String refused = GoogleApiDiagnostics.diagnose("list events",
                new WebApplicationException(Response.status(401).build()));
        assertTrue(refused.contains("never repeat"), refused);
        assertTrue(authTool.startGoogleAuthorization().contains("ten minutes"));
    }
}
