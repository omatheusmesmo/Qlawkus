package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The completion of an authorization from a pasted address, the path that works from any browser.
 * Google's token endpoint is WireMock, so every exchange (or the absence of one) is on record.
 */
@QuarkusTest
@ConnectWireMock
class GoogleAuthorizationServiceTest {

    private static final String CALLBACK = "http://localhost:8742/api/google/oauth/callback";
    private static final String PLANTED_CODE = "4/0AQSTgQE-planted-authorization-code";
    private static final String TOKENS =
            "{\"access_token\":\"at\",\"refresh_token\":\"rt\",\"token_type\":\"Bearer\",\"expires_in\":3600}";

    WireMock wiremock;

    @Inject
    GoogleAuthorizationUrls urls;

    @Inject
    GoogleAuthorizationService service;

    @Inject
    GoogleAuthConfig config;

    @Inject
    CredentialVaultService vault;

    @Inject
    OAuthCompletionProbe completions;

    @BeforeEach
    void stubTheTokenEndpoint() {
        wiremock.resetToDefaultMappings();
        wiremock.resetRequests();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/token"))
                .willReturn(WireMock.okJson(TOKENS)));
        completions.seen.clear();
    }

    private ConsentQuery consent() {
        return new ConsentQuery(urls.issue(null, null, null));
    }

    private static String address(String code, String state) {
        return CALLBACK + "?state=" + state + "&code=" + code + "&scope=email";
    }

    private List<LoggedRequest> exchanges() {
        return wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/token")));
    }

    private static String formField(LoggedRequest request, String name) {
        for (String pair : request.getBodyAsString().split("&")) {
            int eq = pair.indexOf('=');
            if (URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8).equals(name)) {
                return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static String s256(String verifier) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    }

    @Test
    void aValidAddressExchangesTheCodeWithTheVerifierThatMatchesTheChallenge() throws Exception {
        ConsentQuery consent = consent();

        GoogleAuthorizationService.Outcome outcome =
                service.completeFromAddress(address("the-code", consent.get("state")), "console");

        assertTrue(outcome.authorized(), outcome.message());
        assertEquals(1, exchanges().size());
        LoggedRequest exchange = exchanges().get(0);
        assertEquals("the-code", formField(exchange, "code"));
        assertEquals(config.redirectUri(), formField(exchange, "redirect_uri"));
        assertEquals(consent.get("code_challenge"), s256(formField(exchange, "code_verifier")));
    }

    @Test
    void theRefreshTokenAndTheRequestedScopesAreStored() {
        ConsentQuery consent = consent();

        service.completeFromAddress(address("code-1", consent.get("state")), "console");

        Awaitility.await().untilAsserted(() -> {
            assertEquals("rt", vault.getDecryptedRefreshToken());
            assertEquals(urls.requestedScopes(), vault.grantedScopes().orElseThrow());
        });
    }

    @Test
    void aStateCannotBeUsedTwice() {
        String state = consent().get("state");

        assertTrue(service.completeFromAddress(address("code-1", state), "console").authorized());
        GoogleAuthorizationService.Outcome second = service.completeFromAddress(address("code-2", state), "console");

        assertFalse(second.authorized());
        assertEquals(GoogleAuthorizationService.Status.INVALID_STATE, second.status());
        assertEquals(1, exchanges().size());
    }

    @Test
    void anUnknownStateIsRefusedWithoutAnExchange() {
        GoogleAuthorizationService.Outcome outcome =
                service.completeFromAddress(address("code-1", "never-issued"), "console");

        assertEquals(GoogleAuthorizationService.Status.INVALID_STATE, outcome.status());
        assertEquals(0, exchanges().size());
    }

    @Test
    void anAddressOnAnotherPathIsRefusedWithoutAnExchangeAndWithoutConsumingTheState() {
        String state = consent().get("state");

        GoogleAuthorizationService.Outcome wrong =
                service.completeFromAddress("http://localhost:8742/somewhere/else?code=c&state=" + state, "console");

        assertEquals(GoogleAuthorizationService.Status.WRONG_PATH, wrong.status());
        assertTrue(wrong.message().contains("/api/google/oauth/callback"), wrong.message());
        assertEquals(0, exchanges().size());
        assertTrue(service.completeFromAddress(address("c", state), "console").authorized());
    }

    @Test
    void textThatIsNotAnAddressIsRefusedWithoutAnExchange() {
        GoogleAuthorizationService.Outcome outcome = service.completeFromAddress(PLANTED_CODE, "console");

        assertEquals(GoogleAuthorizationService.Status.NOT_AN_ADDRESS, outcome.status());
        assertFalse(outcome.message().contains(PLANTED_CODE), outcome.message());
        assertEquals(0, exchanges().size());
    }

    @Test
    void aMissingCodeIsRefusedWithoutAnExchangeAndTheStateStaysUsable() {
        String state = consent().get("state");

        GoogleAuthorizationService.Outcome outcome =
                service.completeFromAddress(CALLBACK + "?state=" + state, "console");

        assertEquals(GoogleAuthorizationService.Status.MISSING_CODE_OR_STATE, outcome.status());
        assertEquals(0, exchanges().size());
        assertTrue(service.completeFromAddress(address("c", state), "console").authorized());
    }

    @Test
    void aMissingStateIsRefusedWithoutAnExchange() {
        GoogleAuthorizationService.Outcome outcome =
                service.completeFromAddress(CALLBACK + "?code=" + PLANTED_CODE, "console");

        assertEquals(GoogleAuthorizationService.Status.MISSING_CODE_OR_STATE, outcome.status());
        assertEquals(0, exchanges().size());
    }

    @Test
    void anErrorGoogleReportedIsRelayedWithoutAnExchange() {
        GoogleAuthorizationService.Outcome outcome = service.completeFromAddress(
                CALLBACK + "?error=access_denied&state=" + consent().get("state"), "console");

        assertEquals(GoogleAuthorizationService.Status.GOOGLE_ERROR, outcome.status());
        assertTrue(outcome.message().contains("access_denied"), outcome.message());
        assertEquals(0, exchanges().size());
    }

    @Test
    void aRejectedCodeIsReportedAndTheStateIsSpent() {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/token")).atPriority(1)
                .willReturn(WireMock.aResponse().withStatus(400).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":\"invalid_grant\",\"error_description\":\"Bad Request\"}")));
        String state = consent().get("state");

        GoogleAuthorizationService.Outcome outcome =
                service.completeFromAddress(address(PLANTED_CODE, state), "console");

        assertEquals(GoogleAuthorizationService.Status.EXCHANGE_FAILED, outcome.status());
        assertEquals(GoogleAuthorizationService.Status.INVALID_STATE,
                service.completeFromAddress(address(PLANTED_CODE, state), "console").status());
    }

    @Test
    void theCodeNeverAppearsInAnyLogRecordOrReplyOnAnyOutcome() {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/token")).atPriority(1)
                .withRequestBody(WireMock.containing("-rejected"))
                .willReturn(WireMock.aResponse().withStatus(400).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":\"invalid_grant\",\"error_description\":\"Bad Request\"}")));

        try (CapturedLogs logs = new CapturedLogs()) {
            String accepted = consent().get("state");
            String rejected = consent().get("state");
            List<GoogleAuthorizationService.Outcome> outcomes = List.of(
                    service.completeFromAddress(address(PLANTED_CODE, accepted), "chat"),
                    service.completeFromAddress(address(PLANTED_CODE, accepted), "chat"),
                    service.completeFromAddress(address(PLANTED_CODE + "-rejected", rejected), "chat"),
                    service.completeFromAddress(address(PLANTED_CODE, "never-issued"), "chat"),
                    service.completeFromAddress(CALLBACK + "?code=" + PLANTED_CODE, "chat"),
                    service.completeFromAddress("http://localhost:8742/other?code=" + PLANTED_CODE + "&state=x", "chat"));

            for (GoogleAuthorizationService.Outcome outcome : outcomes) {
                assertFalse(outcome.message().contains(PLANTED_CODE), outcome.message());
            }
            assertFalse(logs.text().contains(PLANTED_CODE), () -> "the code reached the logs:\n" + logs.text());
            assertTrue(logs.text().contains("code=present"), logs.text());
            assertTrue(logs.text().contains("state=valid"), logs.text());
            assertTrue(logs.text().contains("state=invalid"), logs.text());
        }
    }

    @Test
    void aStateIssuedBeforePkceExistedStillCompletesWithoutAVerifier() {
        String legacyToken = "legacy-state-without-verifier";
        persistLegacyState(legacyToken);

        GoogleAuthorizationService.Outcome outcome =
                service.completeFromAddress(address("legacy-code", legacyToken), "console");

        assertTrue(outcome.authorized(), outcome.message());
        assertEquals(1, exchanges().size());
        assertEquals(null, formField(exchanges().get(0), "code_verifier"));
    }

    @Transactional
    void persistLegacyState(String token) {
        GoogleOAuthState legacy = new GoogleOAuthState();
        legacy.token = token;
        legacy.expiresAt = Instant.now().plusSeconds(300);
        legacy.persist();
    }

    @Test
    void aResponseWithoutARefreshTokenIsReportedAndTheNextUrlForcesConsent() {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/token")).atPriority(1)
                .willReturn(WireMock.okJson(
                        "{\"access_token\":\"at\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));
        String state = consent().get("state");

        GoogleAuthorizationService.Outcome outcome = service.completeFromAddress(address("c", state), "console");

        assertEquals(GoogleAuthorizationService.Status.NO_REFRESH_TOKEN, outcome.status());
        assertEquals("consent", consent().get("prompt"));
    }

    @Test
    void anAuthorizationStartedFromAChatTellsThatChatItCompleted() {
        String crewConversation = "qlawkus-crew-0123456789abcdef-research";
        String state = new ConsentQuery(urls.issue(crewConversation, "telegram", "42")).get("state");

        GoogleAuthorizationService.Outcome outcome = service.completeFromAddress(address("c", state), "chat");

        assertTrue(outcome.authorized());
        assertTrue(outcome.message().contains("earlier request"), outcome.message());
        Awaitility.await().untilAsserted(() -> {
            assertEquals(1, completions.seen.size());
            assertEquals("42", completions.seen.get(0).chatId());
        });
    }

    @Test
    void anAuthorizationStartedFromTheConsoleHasNoChatToNotify() throws Exception {
        String state = consent().get("state");

        GoogleAuthorizationService.Outcome outcome = service.completeFromAddress(address("c", state), "console");

        assertTrue(outcome.authorized());
        assertFalse(outcome.message().contains("earlier request"), outcome.message());
        Thread.sleep(300);
        assertTrue(completions.seen.isEmpty());
    }
}
