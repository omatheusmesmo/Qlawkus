package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;

import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/**
 * The language decision has a shorter deadline than the client of the model. The provider client repeats a call
 * that was interrupted, and the guards send a failed one to the next tier: either makes the owner wait again for
 * an answer that comes too late.
 */
@QuarkusTest
@TestProfile(ReplyLanguageDeadlineTest.PatientClient.class)
@ConnectWireMock
class ReplyLanguageDeadlineTest {

    private static final String COMPLETIONS = "/v1/chat/completions";

    public static class PatientClient implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qlawkus.openai.kind", "nvidia",
                    "quarkus.langchain4j.openai.\"primary\".timeout", "15s",
                    "quarkus.langchain4j.\"primary\".chat-model.provider", "openai");
        }
    }

    WireMock wiremock;

    @Inject
    ReplyLanguageModel languages;

    @Test
    void aDecisionThatRunsOutOfTimeCostsOneRequest() {
        wiremock.resetRequests();
        StubMapping silent = wiremock.register(WireMock.post(WireMock.urlEqualTo(COMPLETIONS)).atPriority(1)
                .willReturn(WireMock.aResponse().withStatus(200).withFixedDelay(9000)));
        try {
            long started = System.nanoTime();

            assertThrows(RuntimeException.class, () -> languages.classify("{}"));

            long waited = Duration.ofNanos(System.nanoTime() - started).toMillis();
            assertTrue(waited < 5500, "waited " + waited + " ms");
            assertEquals(1, wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo(COMPLETIONS))).size());
        } finally {
            wiremock.removeStubMapping(silent);
        }
    }
}
