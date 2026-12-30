package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/**
 * A link lasts ten minutes, so one made while nobody reads is dead when the owner sees it, and the model repeats it
 * later (#1433).
 */
@QuarkusTest
@ConnectWireMock
@TestProfile(VaultRenewalProfile.class)
class GoogleUnattendedLinkTest {

    private static final String LINK = "https://accounts.google.com/";
    private static final String SCOPE = "https://www.googleapis.com/auth/calendar.events";

    WireMock wiremock;

    @Inject
    AgentDeliveryContext delivery;

    @Inject
    GoogleApiExecutor executor;

    @Inject
    @QlawTool
    GoogleAuthTool authTool;

    @BeforeEach
    void aCredentialThatStillRenews() {
        wiremock.resetToDefaultMappings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/token")).willReturn(WireMock.okJson(
                "{\"access_token\":\"at\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));
        QuarkusTransaction.requiringNew().run(() -> {
            GoogleCredential.deleteAll();
            GoogleCredential credential = new GoogleCredential();
            credential.provider = "google";
            credential.encryptedRefreshToken = new AesEncryptor("passphrase-renewal").encrypt("stored-refresh-token");
            credential.tokenType = "Bearer";
            credential.persist();
        });
    }

    @ParameterizedTest
    @CsvSource({ ConversationId.HEARTBEAT + ", false", "conversation-1, true" })
    void aTurnNobodyReadsGetsNoLink(String conversation, boolean unattended) {
        try (AgentDeliveryContext.Scope turn = delivery.scoped(conversation, "telegram", "42", unattended)) {
            String answer = authTool.startGoogleAuthorization();
            assertFalse(answer.contains(LINK), answer);
            assertTrue(answer.contains("Google step of the console"), answer);

            String refused = refusedForScope();
            assertFalse(refused.contains(LINK), refused);
            assertTrue(refused.contains("insufficient scope"), refused);
        }
    }

    @Test
    void aTurnOfTheOwnerGetsTheLink() {
        try (AgentDeliveryContext.Scope turn = delivery.scoped("conversation-1", "telegram", "42", false)) {
            assertTrue(authTool.startGoogleAuthorization().contains(LINK));
            assertTrue(refusedForScope().contains(LINK));
        }
    }

    private String refusedForScope() {
        return assertThrows(GoogleInsufficientScopeException.class,
                () -> executor.executeWithAuthRetry(List.of(SCOPE), () -> {
                    throw new WebApplicationException(Response.status(403)
                            .header("WWW-Authenticate", "Bearer error=\"insufficient_scope\", scope=\"" + SCOPE + "\"")
                            .entity("{\"error\":\"insufficient_scope\"}").build());
                })).formatForOperation("list events");
    }
}
