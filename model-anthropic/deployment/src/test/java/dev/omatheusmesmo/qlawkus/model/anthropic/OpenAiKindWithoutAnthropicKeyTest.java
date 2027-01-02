package dev.omatheusmesmo.qlawkus.model.anthropic;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.model.ActiveModel;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/**
 * Proves that selecting an OpenAI-compatible kind while {@code model-anthropic} is on the classpath
 * starts cleanly with no Anthropic API key configured.
 */
@QuarkusTest
@TestProfile(OpenAiKindWithoutAnthropicKeyTest.NvidiaProfile.class)
class OpenAiKindWithoutAnthropicKeyTest {

    public static class NvidiaProfile implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "LLM_KIND", "nvidia",
                    "LLM_API_KEY", "nv-test-only");
        }
    }

    @Inject
    ActiveModel active;

    @Test
    void nvidiaStartsWithoutAnAnthropicKey() {
        assertEquals("nvidia", active.kind());
        assertEquals("openai", active.nativePrefix());
    }
}
