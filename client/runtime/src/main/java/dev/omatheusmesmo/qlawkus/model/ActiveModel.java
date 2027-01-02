package dev.omatheusmesmo.qlawkus.model;

import java.time.Duration;
import java.util.Locale;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;

/**
 * The chat client this start uses: the kind, the native prefix of its keys, and the model, key, address and timeout
 * those keys hold. Every OpenAI compatible kind shares the {@code openai} prefix. A later client adds its own.
 */
@ApplicationScoped
public class ActiveModel {

    private static final String DEFAULT_KIND = "openai";
    private static final String KIND = "qlawkus.openai.kind";
    private static final String KIND_ALIAS = "LLM_KIND";
    private static final String OPENAI = "openai";
    private static final String ANTHROPIC = "anthropic";
    private static final Duration EXTENSION_TIMEOUT = Duration.ofSeconds(10);

    private final Config config;

    @Inject
    public ActiveModel(Config config) {
        this.config = config;
    }

    public static ActiveModel of(Config config) {
        return new ActiveModel(config);
    }

    public static ActiveModel current() {
        return of(ConfigProvider.getConfig());
    }

    public String kind() {
        return ProviderKind.of(read(KIND).or(() -> read(KIND_ALIAS)).orElse(DEFAULT_KIND)).name()
                .toLowerCase(Locale.ROOT);
    }

    public String nativePrefix() {
        return ProviderKind.ANTHROPIC.name().equalsIgnoreCase(kind()) ? ANTHROPIC : OPENAI;
    }

    public Optional<String> model(String tier) {
        return read("quarkus.langchain4j.%s.\"%s\".chat-model.model-name".formatted(nativePrefix(), namedChatTier(tier)));
    }

    public Optional<String> key() {
        return read("quarkus.langchain4j.%s.\"%s\".api-key".formatted(nativePrefix(), namedChatTier(ServedTier.PRIMARY)));
    }

    public Optional<String> baseUrl() {
        return read("quarkus.langchain4j.%s.\"%s\".base-url".formatted(nativePrefix(), namedChatTier(ServedTier.PRIMARY)));
    }

    public Duration timeout(String tier) {
        String prefix = nativePrefix();
        String named = namedChatTier(tier);
        return config.getOptionalValue("quarkus.langchain4j.%s.\"%s\".timeout".formatted(prefix, named), Duration.class)
                .or(() -> config.getOptionalValue("quarkus.langchain4j.%s.timeout".formatted(prefix), Duration.class))
                .or(() -> config.getOptionalValue("quarkus.langchain4j.timeout", Duration.class))
                .orElse(EXTENSION_TIMEOUT);
    }

    public Optional<String> endpoint(String tier, String modelKind) {
        String named = "chat-model".equals(modelKind) ? namedChatTier(tier) : tier;
        return config.getOptionalValue("quarkus.langchain4j.\"%s\".%s.provider".formatted(named, modelKind), String.class)
                .flatMap(provider -> config
                        .getOptionalValue("quarkus.langchain4j.%s.\"%s\".base-url".formatted(provider, named),
                                String.class)
                        .or(() -> "ollama".equals(provider) ? Optional.of("http://localhost:11434") : Optional.empty()));
    }

    private String namedChatTier(String tier) {
        if (ANTHROPIC.equals(nativePrefix()) && !ServedTier.FALLBACK.equals(tier)) {
            return "anthropic-" + tier;
        }
        return tier;
    }

    private Optional<String> read(String key) {
        return config.getOptionalValue(key, String.class).map(String::strip).filter(value -> !value.isEmpty());
    }
}
