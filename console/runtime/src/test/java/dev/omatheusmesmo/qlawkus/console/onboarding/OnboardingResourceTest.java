package dev.omatheusmesmo.qlawkus.console.onboarding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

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

    private static OnboardingResource resource(Map<String, String> written, Map<String, Object> model) {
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
        return new OnboardingResource(null, resultTemplate, null, secrets, null, null, null, null);
    }
}
