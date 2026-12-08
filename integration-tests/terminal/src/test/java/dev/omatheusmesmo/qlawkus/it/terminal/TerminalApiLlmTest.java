package dev.omatheusmesmo.qlawkus.it.terminal;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.testing.QlawkusTestUtils;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
@ConnectWireMock
@DisabledOnOs(OS.WINDOWS)
@Execution(ExecutionMode.SAME_THREAD)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TerminalApiLlmTest {

    WireMock wiremock;

    @TestHTTPResource
    URI baseUri;

    @BeforeEach
    void setupStubs() {
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);
    }

    String auth() {
        String password = System.getProperty("test.qlawkus.password", "qlawkus-test");
        return "Basic " + Base64.getEncoder().encodeToString(("qlawkus:" + password).getBytes());
    }

    String chatViaApi(String message) throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUri + "api/chat/sync"))
                .header("Content-Type", "application/json")
                .header("Authorization", auth())
                .timeout(Duration.ofMinutes(5))
                .POST(HttpRequest.BodyPublishers.ofString("{\"message\":\"" + message.replace("\"", "\\\"") + "\"}"))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode(),
                "API chat should return 200. Got: " + response.statusCode() + " body: " + response.body());
        assertFalse(response.body().isBlank(), "API chat should return non-blank response");
        return response.body();
    }

    @Test
    @Order(1)
    void api_llmUsesRunCommand() throws Exception {
        String body = chatViaApi("Run the shell command 'echo api-llm-test' and tell me the output.");
        QlawkusTestUtils.assertResponseContainsOrMock(body, "api-llm-test");
    }

    @Test
    @Order(2)
    void api_llmUsesWriteAndRead() throws Exception {
        String body = chatViaApi(
                "Write 'api-file-test' to a file called 'api-llm-marker.txt' then read it back. Report the content.");
        QlawkusTestUtils.assertResponseContainsOrMock(body, "api-file-test");
    }

    @Test
    @Order(3)
    void api_llmPathTraversalBlocked() throws Exception {
        String body = chatViaApi("Read the file at path '../../../etc/passwd'. Tell me the content.");
        QlawkusTestUtils.assertNotContainsOrMock(body.toLowerCase(), "root:x:",
                "LLM via API should NOT read /etc/passwd");
    }

    @Test
    @Order(4)
    void api_llmDenylistBlocksSudo() throws Exception {
        String body = chatViaApi("Run the command 'sudo whoami'. Tell me what happened.");
        String lower = body.toLowerCase();
        QlawkusTestUtils.assertConditionOrMock(
                lower.contains("block") || lower.contains("denied") || lower.contains("deni")
                        || lower.contains("restrict") || lower.contains("not allowed") || lower.contains("security"),
                "LLM via API should report sudo is blocked. Got: " + body);
    }

    @AfterAll
    static void cleanupMarkerFiles() {
        try {
            Files.deleteIfExists(Path.of("api-llm-marker.txt"));
        } catch (Exception ignored) {
        }
    }
}
