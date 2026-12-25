package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/**
 * The deadline must be armed for an OpenAI compatible tier as the application is configured, not only when
 * a test names a timeout by hand: with no timeout set for the model the client falls back to the
 * extension's, and so does the deadline.
 */
@QuarkusTest
@TestProfile(ClientDeadlineTest.OpenAiWithoutAnExplicitTimeout.class)
class ClientDeadlineTest {

    public static class OpenAiWithoutAnExplicitTimeout implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("quarkus.langchain4j.\"primary\".chat-model.provider", "openai");
        }
    }

    @Test
    void theOpenAiTiersAreArmedWithoutATimeoutNamedForThem() {
        assertTrue(ClientDeadline.forModel("primary").active());
        assertTrue(ClientDeadline.forModel("secondary").active());
    }
}
