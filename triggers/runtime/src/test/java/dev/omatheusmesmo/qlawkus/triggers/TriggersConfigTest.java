package dev.omatheusmesmo.qlawkus.triggers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.triggers.TriggersConfig.NamedTrigger;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;

class TriggersConfigTest {

    @Test
    void aTriggerIsReadFromThePropertiesUnderItsName() {
        TriggersConfig config = config(Map.of(
                "qlawkus.triggers.\"github-deploy\".prompt", "Summarize the event.",
                "qlawkus.triggers.\"github-deploy\".secret", "example-trigger-secret",
                "qlawkus.triggers.\"github-deploy\".auth", "hmac",
                "qlawkus.triggers.\"github-deploy\".max-body-bytes", "4096",
                "qlawkus.triggers.\"github-deploy\".per-minute", "2"));

        NamedTrigger trigger = config.named().get("github-deploy");
        assertEquals("Summarize the event.", trigger.prompt());
        assertEquals(Optional.of("example-trigger-secret"), trigger.secret());
        assertEquals(TriggerAuthMode.HMAC, trigger.auth());
        assertEquals(4096, trigger.maxBodyBytes());
        assertEquals(2, trigger.perMinute());
        assertEquals(Optional.empty(), trigger.provider());
    }

    @Test
    void aTriggerKeepsTheDefaultsForWhatIsNotSet() {
        NamedTrigger trigger = config(Map.of("qlawkus.triggers.\"form\".prompt", "Summarize the event."))
                .named().get("form");

        assertEquals(TriggerAuthMode.BEARER, trigger.auth());
        assertEquals(TriggerKind.GENERIC, trigger.kind());
        assertEquals(Optional.empty(), trigger.github().repositories());
        assertEquals(16384, trigger.maxBodyBytes());
        assertEquals(6, trigger.perMinute());
        assertEquals(Optional.empty(), trigger.secret());
    }

    @Test
    void aGithubTriggerReadsItsKindAndRepositories() {
        NamedTrigger trigger = config(Map.of(
                "qlawkus.triggers.\"github-events\".prompt", "Summarize the event.",
                "qlawkus.triggers.\"github-events\".kind", "github",
                "qlawkus.triggers.\"github-events\".github.repositories", "acme/app,acme/api"))
                .named().get("github-events");

        assertEquals(TriggerKind.GITHUB, trigger.kind());
        assertEquals(Optional.of(List.of("acme/app", "acme/api")), trigger.github().repositories());
    }

    @Test
    void nothingIsConfiguredByDefault() {
        assertTrue(config(Map.of()).named().isEmpty());
    }

    private static TriggersConfig config(Map<String, String> properties) {
        SmallRyeConfig config = new SmallRyeConfigBuilder()
                .withSources(new PropertiesConfigSource(properties, "test", 100))
                .withMapping(TriggersConfig.class)
                .build();
        return config.getConfigMapping(TriggersConfig.class);
    }
}
