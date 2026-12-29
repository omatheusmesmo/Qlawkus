package dev.omatheusmesmo.qlawkus.deployment;

import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;

import dev.omatheusmesmo.qlawkus.deployment.EgressProcessor.ProvidersVisitor;

class EgressProcessorTest {

    @Test
    void aLibraryWithoutTheMethodStopsTheBuild() {
        ProvidersVisitor visitor = new ProvidersVisitor(new ClassWriter(0));

        assertThrows(IllegalStateException.class, visitor::visitEnd);
    }
}
