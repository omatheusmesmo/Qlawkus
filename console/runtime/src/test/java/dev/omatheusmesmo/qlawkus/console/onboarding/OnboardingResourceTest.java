package dev.omatheusmesmo.qlawkus.console.onboarding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.omatheusmesmo.qlawkus.model.TierSource;
import dev.omatheusmesmo.qlawkus.secrets.DiscordBotToken;
import dev.omatheusmesmo.qlawkus.secrets.KeystoreSecretWriter;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;

class OnboardingResourceTest {

    // thrillhousebot:allow-secret synthetic test token matching bot token shape, never a real credential
    private static final String VALID_DISCORD_TOKEN = "MTIzNDU2Nzg5MDEyMzQ1Njcx.Yz9hYw.abcdefghijklmnopqrstuvwxyz";

    @Test
    void rejectsMalformedDiscordTokenWithoutSavingIt() {
        Map<String, String> written = new HashMap<>();
        Map<String, Object> model = new HashMap<>();
        OnboardingResource resource = resource(written, model);

        resource.saveMessagingToken(DiscordBotToken.BOT_TOKEN_PROPERTY, "client-secret-not-bot-token");

        assertTrue(written.isEmpty());
        assertFalse((Boolean) model.get("ok"));
        assertTrue(String.valueOf(model.get("message")).contains("Discord Developer Portal"));
    }

    @Test
    void savesValidDiscordTokenFormat() {
        Map<String, String> written = new HashMap<>();
        Map<String, Object> model = new HashMap<>();
        OnboardingResource resource = resource(written, model);

        resource.saveMessagingToken(" " + DiscordBotToken.BOT_TOKEN_PROPERTY + " ", " " + VALID_DISCORD_TOKEN + " ");

        assertEquals(Map.of(DiscordBotToken.BOT_TOKEN_PROPERTY, VALID_DISCORD_TOKEN), written);
        assertEquals(Boolean.TRUE, model.get("ok"));
    }

    @Test
    void savesNonDiscordMessagingTokensWithoutDiscordFormatCheck() {
        Map<String, String> written = new HashMap<>();
        Map<String, Object> model = new HashMap<>();
        OnboardingResource resource = resource(written, model);

        resource.saveMessagingToken("qlawkus.messaging.telegram.bot-token", "123456:telegram-token");

        assertEquals(Map.of("qlawkus.messaging.telegram.bot-token", "123456:telegram-token"), written);
        assertEquals(Boolean.TRUE, model.get("ok"));
    }

    @Test
    void savesAnthropicSettingsUnderAnthropicKeysNeverOpenAi() {
        Map<String, String> written = new HashMap<>();
        Map<String, Object> model = new HashMap<>();
        OnboardingResource resource = resource(written, model);

        resource.saveLlm("anthropic", " https://proxy.example/v1/ ", " claude-opus-5-6 ", " sk-ant-example ");

        assertEquals(Map.of(
                "qlawkus.openai.kind", "anthropic",
                "quarkus.langchain4j.anthropic.\"anthropic-primary\".api-key", "sk-ant-example",
                "quarkus.langchain4j.anthropic.\"anthropic-primary\".base-url", "https://proxy.example/v1/",
                "quarkus.langchain4j.anthropic.\"anthropic-primary\".chat-model.model-name", "claude-opus-5-6"),
                written);
        assertEquals(Boolean.TRUE, model.get("ok"));
    }

    @Test
    void choosingAnotherProviderAfterAnthropicUsesOpenAiKeysAgain() {
        Map<String, String> written = new HashMap<>();
        Map<String, Object> model = new HashMap<>();
        OnboardingResource resource = resource(written, model);

        resource.saveLlm("anthropic", "", "claude-sonnet-5-6", "sk-ant-example");
        written.clear();
        resource.saveLlm("nvidia", "", "", "nv-example");

        assertEquals(Map.of(
                "qlawkus.openai.kind", "nvidia",
                "quarkus.langchain4j.openai.\"primary\".api-key", "nv-example"),
                written);
        assertEquals(Boolean.TRUE, model.get("ok"));
    }

    @Test
    void refusesAnthropicWhenItsClientIsNotInTheBuild() {
        Map<String, String> written = new HashMap<>();
        Map<String, Object> model = new HashMap<>();
        OnboardingResource resource = resource(written, model, List.of(client("openai")));

        resource.saveLlm("anthropic", "", "", "sk-ant-example");

        assertEquals(Map.of(), written);
        assertEquals(Boolean.FALSE, model.get("ok"));
    }

    private static TierSource client(String kind) {
        return new TierSource() {
            @Override
            public String kind() {
                return kind;
            }

            @Override
            public ChatModel chat(String tier) {
                throw new UnsupportedOperationException();
            }

            @Override
            public StreamingChatModel streaming(String tier) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private static OnboardingResource resource(Map<String, String> written, Map<String, Object> model) {
        return resource(written, model, List.of(client("openai"), client("anthropic")));
    }

    private static OnboardingResource resource(Map<String, String> written, Map<String, Object> model,
            List<TierSource> clients) {
        KeystoreSecretWriter secrets = new KeystoreSecretWriter(null) {
            @Override
            public void setSecret(String alias, String value) {
                written.put(alias, value);
            }
        };
        TemplateInstance instance = (TemplateInstance) Proxy.newProxyInstance(
                OnboardingResourceTest.class.getClassLoader(),
                new Class<?>[] { TemplateInstance.class },
                (proxy, method, args) -> {
                    if ("data".equals(method.getName()) && args != null && args.length == 2) {
                        model.put(String.valueOf(args[0]), args[1]);
                        return proxy;
                    }
                    return null;
                });
        Template resultTemplate = (Template) Proxy.newProxyInstance(
                OnboardingResourceTest.class.getClassLoader(),
                new Class<?>[] { Template.class },
                (proxy, method, args) -> {
                    if ("data".equals(method.getName()) && args != null && args.length == 2) {
                        model.put(String.valueOf(args[0]), args[1]);
                        return instance;
                    }
                    return null;
                });
        return new OnboardingResource(null, resultTemplate, null, secrets, null, null, null, null, clients);
    }
}
