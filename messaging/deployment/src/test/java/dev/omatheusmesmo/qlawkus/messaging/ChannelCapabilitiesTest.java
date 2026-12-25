package dev.omatheusmesmo.qlawkus.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities.Feature;

class ChannelCapabilitiesTest {

    @Test
    void noneDeclaresNothingAndNoMessageLimit() {
        for (Feature feature : Feature.values()) {
            assertFalse(ChannelCapabilities.NONE.supports(feature), feature.name());
        }
        assertEquals(0, ChannelCapabilities.NONE.maxMessageLength());
    }

    @Test
    void aDeclaredFeatureIsSupportedAndTheOthersAreNot() {
        ChannelCapabilities capabilities = ChannelCapabilities.of(2000, Feature.BUTTONS, Feature.MESSAGE_EDITING);

        assertTrue(capabilities.supports(Feature.BUTTONS));
        assertTrue(capabilities.supports(Feature.MESSAGE_EDITING));
        assertFalse(capabilities.supports(Feature.NATIVE_THREADS));
        assertEquals(2000, capabilities.maxMessageLength());
    }

    @Test
    void theFeatureSetCannotBeChangedAfterwards() {
        ChannelCapabilities capabilities = ChannelCapabilities.of(0, Feature.BUTTONS);

        assertThrows(UnsupportedOperationException.class, () -> capabilities.features().add(Feature.TOPICS));
    }

    @Test
    void aNegativeMessageLimitIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> ChannelCapabilities.of(-1));
    }
}
