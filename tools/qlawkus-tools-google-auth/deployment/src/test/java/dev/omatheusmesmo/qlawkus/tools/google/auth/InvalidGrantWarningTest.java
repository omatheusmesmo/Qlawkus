package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.StartupReport;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/**
 * When Google rejects a refresh token renewal with {@code invalid_grant}, the credential is marked
 * as needing re-authorization (so {@link StartupReport} reports {@code DEGRADED} and never
 * {@code authorized=yes}), and the owner receives at most one chat notice per day with a fresh
 * consent link and paste-back instructions, without reviving finished crew conversations or leaking
 * tokens or secrets to logs.
 */
@QuarkusTest
@ConnectWireMock
@TestProfile(VaultRenewalProfile.class)
class InvalidGrantWarningTest {

    private static final String PASSPHRASE = "passphrase-renewal";
    private static final String REFRESH_TOKEN = "refresh-token-planted-secret";
    private static final String INVALID_GRANT = "{\"error\":\"invalid_grant\"}";
    private static final Pattern CONSENT_URL = Pattern.compile("https://accounts\\.google\\.com/o/oauth2/v2/auth\\S+");

    @Singleton
    static class NoticeProbe {
        final List<WorkflowResultReadyEvent> notices = new CopyOnWriteArrayList<>();

        void onNotice(@ObservesAsync WorkflowResultReadyEvent event) {
            notices.add(event);
        }
    }

    WireMock wiremock;

    @Inject
    CredentialVaultService vault;

    @Inject
    StartupReport startupReport;

    @Inject
    OwnerChatDirectory ownerChats;

    @Inject
    GoogleOAuthStateStore stateStore;

    @Inject
    AgentDeliveryContext deliveryContext;

    @Inject
    @QlawTool
    GoogleAuthTool authTool;

    @Inject
    NoticeProbe probe;

    private Instant baseTime;

    @BeforeEach
    @Transactional
    void setupCredentialAndOwnerChat() {
        wiremock.resetToDefaultMappings();
        GoogleCredential.deleteAll();
        AesEncryptor encryptor = new AesEncryptor(PASSPHRASE);
        GoogleCredential credential = new GoogleCredential();
        credential.provider = "google";
        credential.encryptedRefreshToken = encryptor.encrypt(REFRESH_TOKEN);
        credential.tokenType = "Bearer";
        credential.persist();

        baseTime = Instant.parse("2026-12-01T10:00:00Z");
        vault.useClock(Clock.fixed(baseTime, ZoneOffset.UTC));
        ownerChats.remember("telegram", "4242");
        probe.notices.clear();
        deliveryContext.clear();
    }

    @AfterEach
    void cleanupClockAndContext() {
        vault.useClock(Clock.systemUTC());
        deliveryContext.clear();
    }

    @Test
    void invalidGrantMarksDegradedNotAuthorizedYesAndSendsOneChatNoticePerDay() {
        stubInvalidGrant();

        List<String> appLogs = new CopyOnWriteArrayList<>();
        Logger appLogger = Logger.getLogger("dev.omatheusmesmo.qlawkus");
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getMessage() != null) {
                    appLogs.add(record.getMessage());
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Level previousLevel = appLogger.getLevel();
        appLogger.setLevel(Level.ALL);
        appLogger.addHandler(handler);
        try {
            vault.forceRenewAccessToken();

            DiagnosticLine googleLine = startupReport.collect().stream()
                    .filter(line -> "google".equals(line.subsystem()))
                    .findFirst()
                    .orElseThrow();
            assertEquals(DiagnosticLine.Severity.DEGRADED, googleLine.severity());
            assertFalse(googleLine.summary().contains("authorized=yes"), googleLine.summary());
            assertTrue(googleLine.summary().contains("authorized=no"), googleLine.summary());
            assertTrue(authTool.checkGoogleAuthorization().contains("reauthorization_required"),
                    authTool.checkGoogleAuthorization());

            Awaitility.await().untilAsserted(() -> assertEquals(1, probe.notices.size()));
            WorkflowResultReadyEvent notice = probe.notices.get(0);
            assertEquals("telegram", notice.providerId());
            assertEquals("4242", notice.chatId());
            assertTrue(notice.response().contains("paste"), notice.response());
            Matcher matcher = CONSENT_URL.matcher(notice.response());
            assertTrue(matcher.find(), notice.response());
            ConsentQuery query = new ConsentQuery(matcher.group());
            assertEquals("consent", query.get("prompt"));
            GoogleOAuthState issuedState = stateStore.consume(query.get("state"));
            assertNull(issuedState.memoryId);

            vault.useClock(Clock.fixed(baseTime.plus(Duration.ofHours(23)), ZoneOffset.UTC));
            vault.forceRenewAccessToken();
            assertEquals(1, probe.notices.size());

            vault.useClock(Clock.fixed(baseTime.plus(Duration.ofHours(24)).plusSeconds(1), ZoneOffset.UTC));
            vault.forceRenewAccessToken();
            Awaitility.await().untilAsserted(() -> assertEquals(2, probe.notices.size()));

            vault.persistRefreshToken("new-refresh-token", "openid email profile");
            assertFalse(vault.reauthorizationRequired());
            DiagnosticLine recovered = startupReport.collect().stream()
                    .filter(line -> "google".equals(line.subsystem()))
                    .findFirst()
                    .orElseThrow();
            assertEquals(DiagnosticLine.Severity.OK, recovered.severity());
            assertTrue(recovered.summary().contains("authorized=yes"), recovered.summary());

            String joinedLogs = String.join("\n", appLogs);
            assertFalse(joinedLogs.contains(REFRESH_TOKEN), "refresh token leaked to logs");
            assertFalse(joinedLogs.contains(PASSPHRASE), "passphrase leaked to logs");
            assertFalse(joinedLogs.contains("new-refresh-token"), "new refresh token leaked to logs");
        } finally {
            appLogger.removeHandler(handler);
            appLogger.setLevel(previousLevel);
        }
    }

    @Test
    void invalidGrantDuringCrewTurnDoesNotAttachCrewMemoryIdToConsentState() {
        stubInvalidGrant();
        deliveryContext.set(ConversationId.crew("0123456789abcdef", "research"), "telegram", "4242");

        vault.forceRenewAccessToken();

        Awaitility.await().untilAsserted(() -> assertEquals(1, probe.notices.size()));
        Matcher matcher = CONSENT_URL.matcher(probe.notices.get(0).response());
        assertTrue(matcher.find(), probe.notices.get(0).response());
        ConsentQuery query = new ConsentQuery(matcher.group());
        GoogleOAuthState issuedState = stateStore.consume(query.get("state"));
        assertNull(issuedState.memoryId);
    }

    @Test
    void onceReauthorizationRequiredVaultStopsCallingTokenEndpointUntilReauthorized() {
        stubInvalidGrant();
        wiremock.resetRequests();

        assertNull(vault.getAccessToken());
        assertTrue(vault.reauthorizationRequired());
        assertEquals(1, tokenPostsCount());

        wiremock.resetRequests();

        assertNull(vault.getAccessToken());
        assertNull(vault.getAccessToken());
        vault.renewAccessToken();
        vault.onStartup(new StartupEvent());
        assertTrue(authTool.checkGoogleAuthorization().contains("reauthorization_required"));
        assertEquals(0, tokenPostsCount());

        vault.persistRefreshToken("recovered-rt", "openid email profile");
        wiremock.resetMappings();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/token"))
                .willReturn(WireMock.okJson(
                        "{\"access_token\":\"recovered-at\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));

        assertEquals("recovered-at", vault.getAccessToken());
        assertFalse(vault.reauthorizationRequired());
        assertEquals(1, tokenPostsCount());
    }

    private int tokenPostsCount() {
        return wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/token"))).size();
    }

    private void stubInvalidGrant() {
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/token"))
                .willReturn(WireMock.aResponse().withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody(INVALID_GRANT)));
    }

    public static class MemoryModeProfile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.google.vault.enabled", "false");
        }
    }

    @QuarkusTest
    @ConnectWireMock
    @TestProfile(MemoryModeProfile.class)
    static class MemoryModeReauthorizationTest {

        WireMock wiremock;

        @Inject
        CredentialVaultService vault;

        @Inject
        Event<RefreshTokenCapturedEvent> refreshTokenEvent;

        @BeforeEach
        void resetMappings() {
            wiremock.resetToDefaultMappings();
            wiremock.resetRequests();
        }

        @Test
        void onceReauthorizationRequiredMemoryModeStopsCallingTokenEndpointUntilReauthorized() {
            refreshTokenEvent.fireAsync(new RefreshTokenCapturedEvent("memory-rt", "openid email profile"));
            Awaitility.await().until(vault::hasCredential);
            wiremock.register(WireMock.post(WireMock.urlEqualTo("/token"))
                    .willReturn(WireMock.aResponse().withStatus(400)
                            .withHeader("Content-Type", "application/json")
                            .withBody(INVALID_GRANT)));

            assertNull(vault.getAccessToken());
            assertTrue(vault.reauthorizationRequired());
            assertEquals(1, wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/token"))).size());

            wiremock.resetRequests();

            assertNull(vault.getAccessToken());
            assertNull(vault.getAccessToken());
            vault.renewAccessToken();
            assertEquals(0, wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/token"))).size());

            refreshTokenEvent.fireAsync(new RefreshTokenCapturedEvent("memory-rt-2", "openid email profile"));
            Awaitility.await().until(() -> !vault.reauthorizationRequired());
            wiremock.resetMappings();
            wiremock.register(WireMock.post(WireMock.urlEqualTo("/token"))
                    .willReturn(WireMock.okJson(
                            "{\"access_token\":\"recovered-memory-at\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));

            assertEquals("recovered-memory-at", vault.getAccessToken());
            assertFalse(vault.reauthorizationRequired());
            assertEquals(1, wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/token"))).size());
        }
    }
}
