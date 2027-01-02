package dev.omatheusmesmo.qlawkus.model.anthropic.deployment;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.model.anthropic.AnthropicTierSource;

class AnthropicProcessorTest {

    @Test
    void declaresFeatureAndAllowsOnlyAnthropicTierSourceToTakeBareModels() {
        AnthropicProcessor processor = new AnthropicProcessor();
        assertEquals("qlawkus-model-anthropic", processor.feature().getName());
        assertEquals(AnthropicTierSource.class.getName(), processor.bareAnthropicModels().beanClass());
    }

    @Test
    void theClassInitializedAtRunTimeExistsInTheClient() {
        String deferred = new AnthropicProcessor().runtimeInitClientJsonMapper().getClassName();

        assertDoesNotThrow(() -> Class.forName(deferred, false, getClass().getClassLoader()));
    }
}
