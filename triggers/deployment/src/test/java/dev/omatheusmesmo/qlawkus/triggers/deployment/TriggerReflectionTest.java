package dev.omatheusmesmo.qlawkus.triggers.deployment;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.triggers.TriggerAccepted;
import io.quarkus.deployment.builditem.nativeimage.ReflectiveClassBuildItem;

class TriggerReflectionTest {

    @Test
    void theRunDtoIsRegisteredForNativeReflection() {
        ReflectiveClassBuildItem registered = new TriggersProcessor().acceptedForReflection();

        assertTrue(registered.getClassNames().contains(TriggerAccepted.class.getName()));
        assertTrue(registered.isConstructors());
        assertTrue(registered.isMethods());
        assertTrue(registered.isFields());
    }
}
