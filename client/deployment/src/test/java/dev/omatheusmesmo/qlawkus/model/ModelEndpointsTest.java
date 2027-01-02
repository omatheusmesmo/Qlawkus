package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.time.Duration;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import io.quarkus.runtime.configuration.DurationConverter;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;

/** Which model addresses the agent can reach without the owner listing them. */
class ModelEndpointsTest {

    private static final String[] TIERS = {
            "quarkus.langchain4j.\"primary\".chat-model.provider", "openai",
            "quarkus.langchain4j.\"secondary\".chat-model.provider", "openai",
            "quarkus.langchain4j.\"fallback\".chat-model.provider", "ollama",
            "quarkus.langchain4j.\"fallback\".embedding-model.provider", "ollama",
            "quarkus.langchain4j.openai.\"primary\".base-url", "https://one.example/v1",
            "quarkus.langchain4j.openai.\"secondary\".base-url", "https://two.example/v1",
            "quarkus.langchain4j.openai.base-url", "https://unused.example/v1",
            "qlawkus.embedding.base-url", "https://embedding.example/v1" };

    @Test
    void everyTierInUseIsNamed() {
        assertEquals(Set.of("one.example", "two.example", "embedding.example", "localhost"), hosts(
                "qlawkus.model.secondary-enabled", "true", "qlawkus.model.fallback-enabled", "true"));
    }

    @Test
    void aTierThatIsOffIsNot() {
        assertEquals(Set.of("one.example", "embedding.example"), hosts(
                "qlawkus.model.secondary-enabled", "false", "qlawkus.model.fallback-enabled", "false"));
    }

    @Test
    void anthropicEndpointsReadTheAnthropicNamedChatModels() {
        SmallRyeConfigBuilder values = new SmallRyeConfigBuilder()
                .withConverter(Duration.class, 200, new DurationConverter())
                .withMapping(ModelFallbackConfig.class)
                .withDefaultValue("qlawkus.openai.kind", "anthropic")
                .withDefaultValue("qlawkus.model.secondary-enabled", "true")
                .withDefaultValue("qlawkus.model.fallback-enabled", "true")
                .withDefaultValue("quarkus.langchain4j.\"anthropic-primary\".chat-model.provider", "anthropic")
                .withDefaultValue("quarkus.langchain4j.\"anthropic-secondary\".chat-model.provider", "anthropic")
                .withDefaultValue("quarkus.langchain4j.\"fallback\".chat-model.provider", "ollama")
                .withDefaultValue("quarkus.langchain4j.\"fallback\".embedding-model.provider", "ollama")
                .withDefaultValue("quarkus.langchain4j.anthropic.\"anthropic-primary\".base-url",
                        "https://claude-one.example/v1/")
                .withDefaultValue("quarkus.langchain4j.anthropic.\"anthropic-secondary\".base-url",
                        "https://claude-two.example/v1/")
                .withDefaultValue("quarkus.langchain4j.openai.\"primary\".base-url", "https://unused-openai.example/v1")
                .withDefaultValue("qlawkus.embedding.base-url", "http://ollama.example:11434/v1");
        SmallRyeConfig config = values.build();

        Set<String> resolved = new ModelEndpoints(config, config.getConfigMapping(ModelFallbackConfig.class))
                .endpoints().stream().map(URI::getHost).collect(Collectors.toSet());

        assertEquals(Set.of("claude-one.example", "claude-two.example", "ollama.example", "localhost"), resolved);
    }

    private static Set<String> hosts(String... settings) {
        SmallRyeConfigBuilder values = new SmallRyeConfigBuilder()
                .withConverter(Duration.class, 200, new DurationConverter()).withMapping(ModelFallbackConfig.class);
        String[] all = Stream.of(TIERS, settings).flatMap(Stream::of).toArray(String[]::new);
        for (int i = 0; i < all.length; i += 2) {
            values.withDefaultValue(all[i], all[i + 1]);
        }
        SmallRyeConfig config = values.build();
        return new ModelEndpoints(config, config.getConfigMapping(ModelFallbackConfig.class)).endpoints().stream()
                .map(URI::getHost).collect(Collectors.toSet());
    }
}
