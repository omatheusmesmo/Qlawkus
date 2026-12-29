package dev.omatheusmesmo.qlawkus.deployment;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import jakarta.inject.Singleton;

import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;
import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.AnnotationValue;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.IndexView;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import dev.omatheusmesmo.qlawkus.egress.EgressEndpoints;
import dev.omatheusmesmo.qlawkus.egress.EgressProviders;
import dev.omatheusmesmo.qlawkus.egress.EgressRecorder;
import dev.omatheusmesmo.qlawkus.egress.FixedRestClients;
import io.quarkiverse.langchain4j.jaxrsclient.JaxRsHttpClientBuilder;
import io.quarkus.arc.deployment.SyntheticBeanBuildItem;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.annotations.ExecutionTime;
import io.quarkus.deployment.annotations.Record;
import io.quarkus.deployment.builditem.BytecodeTransformerBuildItem;
import io.quarkus.deployment.builditem.CombinedIndexBuildItem;
import io.quarkus.rest.client.reactive.Url;

/**
 * Puts the filter that lists requests into the HTTP client LangChain4j uses for the chat of Ollama, the Responses API of
 * OpenAI and SearXNG. That client does not take the global providers of the REST client, and its extensions create the
 * builder themselves, so no bean or service can add one. It also finds the REST clients whose address the owner need not
 * list.
 */
class EgressProcessor {

    private static final DotName REGISTER_REST_CLIENT = DotName.createSimple(RegisterRestClient.class);

    private static final DotName URL = DotName.createSimple(Url.class);

    private static final String PROVIDERS = "clientProviders";

    private static final String LIST_GETTER = Type.getMethodDescriptor(Type.getType(List.class));

    private static final String LIST_TO_LIST = Type.getMethodDescriptor(Type.getType(List.class), Type.getType(List.class));

    @BuildStep
    BytecodeTransformerBuildItem listRequestsOfTheLangChain4jClient() {
        return new BytecodeTransformerBuildItem(JaxRsHttpClientBuilder.class.getName(),
                (name, next) -> new ProvidersVisitor(next));
    }

    @BuildStep
    @Record(ExecutionTime.STATIC_INIT)
    SyntheticBeanBuildItem restClientsWithAnAddressOfTheirOwn(EgressRecorder recorder, CombinedIndexBuildItem index) {
        return SyntheticBeanBuildItem.configure(FixedRestClients.class).types(FixedRestClients.class, EgressEndpoints.class)
                .scope(Singleton.class).runtimeValue(recorder.restClients(fixedClients(index.getIndex()))).unremovable()
                .done();
    }

    /** The declared address by client interface, without the clients that are given an address on each call. */
    static Map<String, String> fixedClients(IndexView index) {
        Map<String, String> clients = new TreeMap<>();
        for (AnnotationInstance registration : index.getAnnotations(REGISTER_REST_CLIENT)) {
            ClassInfo client = registration.target().asClass();
            if (!takesAnAddress(client, index)) {
                AnnotationValue address = registration.value("baseUri");
                clients.put(client.name().toString(), address == null ? "" : address.asString());
            }
        }
        return clients;
    }

    private static boolean takesAnAddress(ClassInfo client, IndexView index) {
        return client.hasAnnotation(URL) || client.interfaceNames().stream().map(index::getClassByName)
                .filter(Objects::nonNull).anyMatch(parent -> takesAnAddress(parent, index));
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
