package dev.omatheusmesmo.qlawkus.it.image;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;
import dev.omatheusmesmo.qlawkus.ops.StartupReport;
import dev.omatheusmesmo.qlawkus.secrets.KeystoreSecretWriter;
import dev.omatheusmesmo.qlawkus.store.pg.CognitionBackendState;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.QlawToolProvider;
import dev.omatheusmesmo.qlawkus.tools.brag.BragCleanupJob;
import dev.omatheusmesmo.qlawkus.tools.brag.BragTool;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleOAuthState;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleOAuthStateStore;
import dev.omatheusmesmo.qlawkus.tools.google.auth.RefreshTokenCapturedEvent;
import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import io.quarkus.arc.Arc;
import io.quarkus.test.junit.QuarkusTest;

/**
 * The published image carries the Postgres backend and every tool that owns a database, and is given no
 * JDBC URL for any of them. It must boot on files with all of those databases switched off.
 */
@QuarkusTest
class ImageWithoutDatabaseTest {

    @Inject
    AgentService agentService;

    @Inject
    CognitionBackendState backend;

    @Inject
    @QlawTool
    BragTool bragTool;

    @Inject
    QlawToolProvider tools;

    @Inject
    BragCleanupJob cleanupJob;

    @Inject
    GoogleOAuthStateStore oauthStates;

    @Inject
    Event<RefreshTokenCapturedEvent> refreshTokens;

    @Inject
    KeystoreSecretWriter keystore;

    @Inject
    StartupReport startupReport;

    @Test
    void bootsOnFilesWithEveryDatabaseSwitchedOff() {
        assertNotNull(agentService);
        assertFalse(backend.usesPostgres(), "no URL was given, so the cognition stores are markdown");
        for (String name : List.of("brag", "google-auth")) {
            assertFalse(datasourceIsActive(name), "the " + name + " database must stay off without a URL");
        }
    }

    @Test
    void readinessIsUpWithNoDatabase() {
        given().when().get("/q/health/ready").then().statusCode(200);
    }

    @Test
    void theBragToolSaysItNeedsADatabaseInsteadOfFailing() {
        String reply = bragTool.addAchievement("Shipped the zero-config quickstart", null, null);

        assertTrue(reply.contains("database"), reply);
        assertTrue(bragTool.deleteAchievement(1).contains("database"));
    }

    @Test
    void theModelIsNotOfferedBragToolsThatCannotWork() {
        Set<String> offered = tools.provideTools(null).tools().keySet().stream()
                .map(ToolSpecification::name).collect(Collectors.toSet());

        assertTrue(offered.contains("runCommand"), "the other tools stay: " + offered);
        for (String name : List.of("addAchievement", "generateMarkdownReport", "deleteAchievement")) {
            assertFalse(offered.contains(name), name + " needs the database that is off");
        }
    }

    @Test
    void theBragCleanupJobSkipsQuietlyWithoutADatabase() {
        assertDoesNotThrow(cleanupJob::purgeExpiredEntries);
    }

    @Test
    void googleSignInStateLivesInMemoryWithoutADatabase() {
        String token = oauthStates.issue("memory-1", "discord", "chat-1").token();

        GoogleOAuthState state = oauthStates.consume(token);

        assertEquals("memory-1", state.memoryId);
        assertEquals("chat-1", state.chatId);
        assertNull(oauthStates.consume(token), "a state token works once");
    }

    @Test
    void theGoogleCredentialIsKeptInTheSecretsKeystoreWithoutADatabase() {
        refreshTokens.fireAsync(new RefreshTokenCapturedEvent("image-refresh-token", "openid"))
                .toCompletableFuture().join();

        assertTrue(keystore.readSecret("qlawkus.google-credential").orElseThrow().contains("image-refresh-token"));
        DiagnosticLine google = startupReport.collect().stream()
                .filter(line -> "google".equals(line.subsystem()))
                .findFirst()
                .orElseThrow();
        assertEquals("datasource=off vault=keystore authorized=yes", google.summary());
    }

    private static boolean datasourceIsActive(String name) {
        return Arc.container().instance(AgroalDataSource.class, new DataSource.DataSourceLiteral(name))
                .getBean().isActive();
    }
}
