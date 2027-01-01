package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.quarkus.runtime.configuration.DurationConverter;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;

class ActiveModelTest {

    @Test
    void theCurrentKindsReadTheOpenAiKeys() {
        ActiveModel active = ActiveModel.of(config(Map.of(
                "qlawkus.openai.kind", "nvidia",
                "quarkus.langchain4j.openai.\"primary\".chat-model.model-name", "nvidia/example-primary",
                "quarkus.langchain4j.openai.\"secondary\".chat-model.model-name", "nvidia/example-secondary",
                "quarkus.langchain4j.openai.\"primary\".api-key", "example-key",
                "quarkus.langchain4j.openai.\"primary\".base-url", "https://models.example/v1",
                "quarkus.langchain4j.openai.\"primary\".timeout", "12s")));

        assertEquals("nvidia", active.kind());
        assertEquals("openai", active.nativePrefix());
        assertEquals(Optional.of("nvidia/example-primary"), active.model("primary"));
        assertEquals(Optional.of("nvidia/example-secondary"), active.model("secondary"));
        assertEquals(Optional.of("example-key"), active.key());
        assertEquals(Optional.of("https://models.example/v1"), active.baseUrl());
        assertEquals(Duration.ofSeconds(12), active.timeout("primary"));
    }

    @Test
    void aMissingKindIsOpenAi() {
        ActiveModel active = ActiveModel.of(config(Map.of()));

        assertEquals("openai", active.kind());
        assertEquals("openai", active.nativePrefix());
    }

    @Test
    void theTimeoutFallsBackToTheExtensionThenToTenSeconds() {
        assertEquals(Duration.ofSeconds(20),
                ActiveModel.of(config(Map.of("quarkus.langchain4j.openai.timeout", "20s"))).timeout("primary"));
        assertEquals(Duration.ofSeconds(10), ActiveModel.of(config(Map.of())).timeout("primary"));
    }

    @Test
    void llmKindIsTheAliasOfTheKind() {
        ActiveModel active = ActiveModel.of(config(Map.of("LLM_KIND", "mistral")));

        assertEquals("mistral", active.kind());
    }

    @Test
    void aBlankKeyIsAbsent() {
        ActiveModel active = ActiveModel.of(config(Map.of("quarkus.langchain4j.openai.\"primary\".api-key", "  ")));

        assertTrue(active.key().isEmpty());
    }

    private static SmallRyeConfig config(Map<String, String> values) {
        SmallRyeConfigBuilder builder = new SmallRyeConfigBuilder()
                .withConverter(Duration.class, 200, new DurationConverter());
        values.forEach(builder::withDefaultValue);
        return builder.build();
    }
}
