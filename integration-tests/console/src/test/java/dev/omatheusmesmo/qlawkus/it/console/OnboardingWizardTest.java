package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import dev.omatheusmesmo.qlawkus.tool.shell.GitHubCommandBroker;
import dev.omatheusmesmo.qlawkus.tool.shell.GitHubIdentity;
import dev.omatheusmesmo.qlawkus.tool.shell.GitHubIdentityLookup;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Exercises the onboarding wizard end to end over HTTP, database-free. It proves the wizard is only
 * an orchestrator of the existing admin surfaces: the LLM step lands a secret in the keystore, the
 * capability step stages a manifest through the composition service, and the Phase B steps appear
 * only for capabilities present in the baked manifest (this module bakes messaging.discord and
 * google-workspace so both follow-ups render).
 */
@QuarkusTest
class OnboardingWizardTest {

    private static final String USER = "qlawkus";
    private static final String PASS = "qlawkus-test";
    private static final Path STAGED = Path.of("target/console/state/agent.staged.yml");
    private static final Path KEYSTORE = Path.of("target/console/secrets.p12");
    // thrillhousebot:allow-secret a fake token that only exists in this test, never a real credential
    private static final String GITHUB_TOKEN = "github_pat_" + "a".repeat(30);

    @InjectMock
    GitHubIdentityLookup githubIdentity;

    @InjectMock
    RunAsLauncher runAs;

    @InjectMock
    GitHubCommandBroker githubBroker;

    @BeforeEach
    void clearStagedAndStored() throws IOException {
        when(runAs.enabled()).thenReturn(true);
        Files.deleteIfExists(STAGED);
        Files.deleteIfExists(KEYSTORE);
    }

    @Test
    void githubStepRejectsTokenWhenTheShellIsolationIsOff() {
        when(runAs.enabled()).thenReturn(false);
        when(githubIdentity.lookup(GITHUB_TOKEN))
                .thenReturn(Optional.of(new GitHubIdentity("octocat", 583231L, null, null)));

        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("token", GITHUB_TOKEN)
                .when().post("/console/setup/github")
                .then().statusCode(200)
                .body(containsString("Enable qlawkus.shell.run-as"))
                .body(not(containsString(GITHUB_TOKEN)));

        given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/secrets")
                .then().statusCode(200)
                .body(not(containsString("qlawkus.github.owner")));
    }

    /**
     * The LLM/token steps write real secrets into the throwaway keystore. Remove it afterwards so the
     * next run boots unconfigured again (the keystore outranks application.properties, so a leftover
     * key would otherwise flip the first-run detection and hide the setup banner).
     */
    @AfterAll
    static void removeTestKeystore() throws IOException {
        Files.deleteIfExists(KEYSTORE);
    }

    @Test
    void setupPage_requiresAuthentication() {
        ConsoleAuth.assertRequiresLogin("/console/setup");
        ConsoleAuth.assertPostRequiresLogin("/console/setup/llm");
        ConsoleAuth.assertPostRequiresLogin("/console/setup/github");
    }

    @Test
    void loopbackBrokerEndpointReturnsTheBrokerCommandResult() {
        when(githubBroker.gh(Mockito.any(byte[].class), Mockito.any()))
                .thenReturn(new GitHubCommandBroker.CommandResult("broker ok", "", 0, false));

        given().contentType("application/octet-stream")
                .body(new byte[] { 1 })
                .when().post("/internal/github/gh")
                .then().statusCode(403);

        when(githubBroker.authorized("Bearer integration-test-capability")).thenReturn(true);

        given().contentType("application/octet-stream")
                .header("Authorization", "Bearer integration-test-capability")
                .body(new byte[] { 1 })
                .when().post("/internal/github/gh")
                .then().statusCode(200)
                .body(containsString("broker ok"));

        Mockito.verify(githubBroker).gh(Mockito.any(byte[].class), Mockito.any());
        Mockito.verify(githubBroker).authorized("Bearer integration-test-capability");
    }

    @Test
    void setupPage_namesTheProvidersWithoutEmbeddings() {
        ConsoleAuth.session()
                .when().get("/console/setup")
                .then().statusCode(200)
                .body(containsString("uses the local Ollama: groq, xai, openrouter."));
    }

    @Test
    void setupPage_rendersPhaseAAndPhaseB() {
        ConsoleAuth.session()
                .when().get("/console/setup")
                .then().statusCode(200)
                .body(containsString("href=\"/console/favicon.svg\""))
                .body(containsString("First-run setup"))
                .body(containsString("/console/setup/llm"))
                .body(containsString("/console/setup/github"))
                .body(containsString("type=\"password\""))
                .body(containsString("autocomplete=\"off\""))
                .body(containsString("github.com/settings/personal-access-tokens/new"))
                .body(containsString("Whatever this token can do, the agent can do"))
                .body(containsString("/console/setup/storage"))
                .body(containsString("name=\"capability\""))
                .body(containsString("Google is built in"))
                .body(containsString("/console/setup/messaging"));
    }

    @Test
    void githubStepStoresTokenAndDerivedIdentityWithoutReturningToken() {
        when(githubIdentity.lookup(GITHUB_TOKEN))
                .thenReturn(Optional.of(new GitHubIdentity("octocat", 583231L, null, null)));

        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("token", GITHUB_TOKEN)
                .when().post("/console/setup/github")
                .then().statusCode(200)
                .body(containsString("Connected as @octocat"))
                .body(containsString("octocat &lt;583231+octocat@users.noreply.github.com&gt;"))
                .body(containsString("No restart is needed"))
                .body(not(containsString(GITHUB_TOKEN)));

        given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/secrets")
                .then().statusCode(200)
                .body(containsString("qlawkus.github.owner"))
                .body(not(containsString(GITHUB_TOKEN)));
    }

    @Test
    void githubStepUsesNonBlankIdentityOverrides() {
        when(githubIdentity.lookup(GITHUB_TOKEN))
                .thenReturn(Optional.of(new GitHubIdentity("octocat", 583231L, "Octo Cat", "octo@example.test")));

        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("token", GITHUB_TOKEN)
                .formParam("gitName", "Matheus Cruz")
                .formParam("gitEmail", "matheus@example.test")
                .when().post("/console/setup/github")
                .then().statusCode(200)
                .body(containsString("Connected as @octocat"))
                .body(containsString("Matheus Cruz &lt;matheus@example.test&gt;"))
                .body(not(containsString("Octo Cat")))
                .body(not(containsString("octo@example.test")))
                .body(not(containsString(GITHUB_TOKEN)));
    }

    @Test
    void githubStepRejectsRejectedTokenWithoutStoringItOrEchoingIt() {
        when(githubIdentity.lookup(GITHUB_TOKEN)).thenReturn(Optional.empty());

        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("token", GITHUB_TOKEN)
                .when().post("/console/setup/github")
                .then().statusCode(200)
                .body(containsString("GitHub rejected the token or could not be reached"))
                .body(not(containsString(GITHUB_TOKEN)));

        given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/secrets")
                .then().statusCode(200)
                .body(not(containsString("qlawkus.github.owner")))
                .body(not(containsString("qlawkus.shell.git-name")))
                .body(not(containsString("qlawkus.shell.git-email")));
    }

    @Test
    void githubStepRejectsBlankTokenWithoutCallingGitHubOrStoringAnything() {
        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("token", "  ")
                .when().post("/console/setup/github")
                .then().statusCode(200)
                .body(containsString("A GitHub token is required."));

        Mockito.verifyNoInteractions(githubIdentity);
        given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/secrets")
                .then().statusCode(200)
                .body(not(containsString("qlawkus.github.owner")))
                .body(not(containsString("qlawkus.shell.git-name")))
                .body(not(containsString("qlawkus.shell.git-email")));
    }

    @Test
    void githubStepDoesNotEchoTokenWhenLookupThrows() {
        when(githubIdentity.lookup(GITHUB_TOKEN)).thenThrow(new IllegalStateException("request failed: " + GITHUB_TOKEN));

        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("token", GITHUB_TOKEN)
                .when().post("/console/setup/github")
                .then().statusCode(200)
                .body(containsString("GitHub rejected the token or could not be reached"))
                .body(not(containsString(GITHUB_TOKEN)));

        given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/secrets")
                .then().statusCode(200)
                .body(not(containsString("qlawkus.github.owner")));
    }

    /**
     * With no OAuth client configured - the state a fresh install is in - the Google step reports what
     * the deployment still owes it instead of offering an authorize button that could only fail. The
     * credentials identify the deployment, so the wizard never asks for them here.
     */
    @Test
    void googleStep_waitsForAnOAuthClientInsteadOfOfferingToAuthorize() {
        ConsoleAuth.session()
                .when().get("/console/setup")
                .then().statusCode(200)
                .body(containsString("GOOGLE_CLIENT_ID"))
                .body(not(containsString("/api/google/oauth/start")));
    }

    @Test
    void llmStep_writesTheApiKeySecret() {
        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("apiKey", "real-secret-key")
                .formParam("baseUrl", "https://example.test/v1")
                .when().post("/console/setup/llm")
                .then().statusCode(200)
                .body(containsString("saved"));

        given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/secrets")
                .then().statusCode(200)
                .body(containsString("langchain4j.openai"));
    }

    @Test
    void llmStep_storesTheChosenProviderSoTheEmbeddingModelFollowsIt() {
        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("provider", "nvidia")
                .formParam("apiKey", "real-secret-key")
                .when().post("/console/setup/llm")
                .then().statusCode(200)
                .body(containsString("saved"));

        given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/secrets")
                .then().statusCode(200)
                .body(containsString("qlawkus.openai.kind"));
    }

    @Test
    void llmStep_rejectsAProviderItDoesNotKnowAndStoresNothing() {
        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("provider", "not-a-provider")
                .formParam("apiKey", "real-secret-key")
                .when().post("/console/setup/llm")
                .then().statusCode(200)
                .body(containsString("Unknown provider"));

        given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/secrets")
                .then().statusCode(200)
                .body(not(containsString("qlawkus.openai.kind")))
                .body(not(containsString("langchain4j.openai")));
    }

    @Test
    void storageStep_postgresStoresTheBackendAndTheDatasource() {
        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("backend", "hybrid")
                .formParam("jdbcUrl", "jdbc:postgresql://db:5432/qlawkus")
                .formParam("username", "qlawkus")
                .formParam("password", "secret")
                .when().post("/console/setup/storage")
                .then().statusCode(200)
                .body(containsString("saved"));

        given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/secrets")
                .then().statusCode(200)
                .body(containsString("qlawkus.cognition.backend"))
                .body(containsString("quarkus.datasource.jdbc.url"))
                .body(containsString("quarkus.datasource.username"))
                .body(containsString("quarkus.datasource.password"));
    }

    @Test
    void storageStep_markdownStoresOnlyTheChoice() {
        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("backend", "markdown")
                .when().post("/console/setup/storage")
                .then().statusCode(200)
                .body(containsString("saved"));

        given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/secrets")
                .then().statusCode(200)
                .body(containsString("qlawkus.cognition.backend"))
                .body(not(containsString("quarkus.datasource.jdbc.url")));
    }

    @Test
    void storageStep_postgresNeedsAJdbcUrlAndStoresNothingWithout() {
        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("backend", "pgvector")
                .when().post("/console/setup/storage")
                .then().statusCode(200)
                .body(containsString("JDBC URL"));

        given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/secrets")
                .then().statusCode(200)
                .body(not(containsString("qlawkus.cognition.backend")));
    }

    @Test
    void storageStep_postgresRejectsAJdbcUrlWithoutAHostAndStoresNothing() {
        for (String malformed : new String[] { "jdbc:postgresql:", "jdbc:postgresql://", "jdbc:postgresql:///db" }) {
            ConsoleAuth.session()
                    .contentType("application/x-www-form-urlencoded")
                    .formParam("backend", "pgvector")
                    .formParam("jdbcUrl", malformed)
                    .when().post("/console/setup/storage")
                    .then().statusCode(200)
                    .body(containsString("JDBC URL"));
        }

        given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/secrets")
                .then().statusCode(200)
                .body(not(containsString("qlawkus.cognition.backend")))
                .body(not(containsString("quarkus.datasource.jdbc.url")));
    }

    @Test
    void storageStep_rejectsAStoreItDoesNotKnow() {
        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("backend", "mongo")
                .when().post("/console/setup/storage")
                .then().statusCode(200)
                .body(containsString("Unknown storage"));

        given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/secrets")
                .then().statusCode(200)
                .body(not(containsString("qlawkus.cognition.backend")));
    }

    @Test
    void capabilitiesStep_stagesManifestAlwaysKeepingConsole() {
        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("capability", "brag")
                .when().post("/console/setup/capabilities")
                .then().statusCode(200)
                .body(containsString("staged"));

        given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/composition")
                .then().statusCode(200)
                .body(containsString("brag"))
                .body(containsString("console"));
    }

    @Test
    void messagingStep_writesTheBotTokenSecret() {
        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("property", "qlawkus.messaging.discord.bot-token")
                .formParam("token", "not-a-bot-token")
                .when().post("/console/setup/messaging")
                .then().statusCode(200)
                .body(containsString("Discord Developer Portal"))
                .body(containsString("Nothing was saved"));

        // thrillhousebot:allow-secret synthetic test token matching bot token shape, never a real credential
        String validFormatToken = "MTIzNDU2Nzg5MDEyMzQ1Njcx" + ".Yz9hYw." + "abcdefghijklmnopqrstuvwxyz";
        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("property", "qlawkus.messaging.discord.bot-token")
                .formParam("token", validFormatToken)
                .when().post("/console/setup/messaging")
                .then().statusCode(200)
                .body(containsString("saved"));

        given().auth().preemptive().basic(USER, PASS)
                .when().get("/api/admin/secrets")
                .then().statusCode(200)
                .body(containsString("messaging.discord.bot-token"));
    }
}
