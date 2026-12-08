package dev.omatheusmesmo.qlawkus.messaging.tts;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import dev.omatheusmesmo.qlawkus.cognition.SoulEngine;
import io.quarkus.test.QuarkusExtensionTest;

class SpokenLanguagesPromptTest {

    @RegisterExtension
    static final QuarkusExtensionTest app = new QuarkusExtensionTest()
            .overrideConfigKey("quarkus.http.test-port", "0")
            .overrideConfigKey("quarkus.management.test-port", "0")
            .overrideConfigKey("qlawkus.messaging.tts.enabled", "true")
            .overrideRuntimeConfigKey("LLM_API_KEY", "test-key")
            .overrideRuntimeConfigKey("qlawkus.startup-thought.enabled", "false")
            .overrideRuntimeConfigKey("qlawkus.messaging.tts.enabled", "true")
            .overrideRuntimeConfigKey("qlawkus.messaging.tts.default-language", "en-US")
            .overrideRuntimeConfigKey("qlawkus.agent.state.root", "target/spoken-languages-prompt/state")
            .overrideRuntimeConfigKey("qlawkus.agent.facts.root", "target/spoken-languages-prompt/facts")
            .overrideRuntimeConfigKey("qlawkus.agent.episodic.root", "target/spoken-languages-prompt/journals")
            .overrideRuntimeConfigKey("qlawkus.agent.working-memory.root", "target/spoken-languages-prompt/working-memory")
            .overrideRuntimeConfigKey("qlawkus.skills.roots", "target/spoken-languages-prompt/skills")
            .overrideRuntimeConfigKey("qlawkus.messaging.tts.providers.en.base-url", "http://localhost:8000")
            .overrideRuntimeConfigKey("qlawkus.messaging.tts.providers.en.model", "tts-1")
            .overrideRuntimeConfigKey("qlawkus.messaging.tts.providers.en.voice", "en_ryan")
            .overrideRuntimeConfigKey("qlawkus.messaging.tts.providers.pt.base-url", "http://localhost:8000")
            .overrideRuntimeConfigKey("qlawkus.messaging.tts.providers.pt.model", "tts-1")
            .overrideRuntimeConfigKey("qlawkus.messaging.tts.providers.pt.voice", "pt_br")
            .overrideRuntimeConfigKey("qlawkus.messaging.tts.providers.en_local.base-url", "http://localhost:8000")
            .overrideRuntimeConfigKey("qlawkus.messaging.tts.providers.en_local.model", "tts-1")
            .overrideRuntimeConfigKey("qlawkus.messaging.tts.providers.en_local.voice", "en_ryan");

    @Inject
    SoulEngine soul;

    @Test
    void theVoiceSectionNamesTheLanguagesWithAProviderAndTheDefault() {
        String prompt = soul.getSystemMessage("spoken-languages-prompt").orElseThrow();

        assertTrue(prompt.contains("## Voice Replies"), prompt);
        assertTrue(prompt.contains("A voice exists for these language codes: en, pt"), prompt);
        assertTrue(prompt.contains("if that language is not in the list, pass en."), prompt);
        assertFalse(prompt.contains("en_local"), prompt);
    }
}
