package dev.omatheusmesmo.qlawkus.deployment;

import java.util.List;

import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import dev.omatheusmesmo.qlawkus.egress.EgressProviders;
import io.quarkiverse.langchain4j.jaxrsclient.JaxRsHttpClientBuilder;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.BytecodeTransformerBuildItem;

/**
 * Puts the filter that lists requests into the HTTP client LangChain4j uses for the chat of Ollama, the Responses API of
 * OpenAI and SearXNG. That client does not take the global providers of the REST client, and its extensions create the
 * builder themselves, so no bean or service can add one.
 */
class EgressProcessor {

    private static final String PROVIDERS = "clientProviders";

    private static final String LIST_GETTER = Type.getMethodDescriptor(Type.getType(List.class));

    private static final String LIST_TO_LIST = Type.getMethodDescriptor(Type.getType(List.class), Type.getType(List.class));

    @BuildStep
    BytecodeTransformerBuildItem listRequestsOfTheLangChain4jClient() {
        return new BytecodeTransformerBuildItem(JaxRsHttpClientBuilder.class.getName(),
                (name, next) -> new ProvidersVisitor(next));
    }

    /** Fails the build when the library no longer has the method, because the report would silently miss the models. */
    static final class ProvidersVisitor extends ClassVisitor {

        private boolean found;

        ProvidersVisitor(ClassVisitor next) {
            super(Opcodes.ASM9, next);
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                String[] exceptions) {
            MethodVisitor method = super.visitMethod(access, name, descriptor, signature, exceptions);
            if (!PROVIDERS.equals(name) || !LIST_GETTER.equals(descriptor)) {
                return method;
            }
            found = true;
            return new MethodVisitor(Opcodes.ASM9, method) {

                @Override
                public void visitInsn(int opcode) {
                    if (opcode == Opcodes.ARETURN) {
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, Type.getInternalName(EgressProviders.class), "with",
                                LIST_TO_LIST, false);
                    }
                    super.visitInsn(opcode);
                }
            };
        }

        @Override
        public void visitEnd() {
            if (!found) {
                throw new IllegalStateException("JaxRsHttpClientBuilder." + PROVIDERS + " is gone, so the requests of the "
                        + "models that use it would be missing from the list of hosts the agent reaches");
            }
            super.visitEnd();
        }
    }
}
