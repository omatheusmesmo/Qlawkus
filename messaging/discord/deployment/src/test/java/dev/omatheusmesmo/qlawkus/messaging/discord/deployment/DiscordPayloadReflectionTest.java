package dev.omatheusmesmo.qlawkus.messaging.discord.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.jboss.jandex.Index;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.BeanDescription;
import com.fasterxml.jackson.databind.DeserializationConfig;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.introspect.AnnotatedMember;
import com.fasterxml.jackson.databind.introspect.AnnotatedMethod;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;

import discord4j.common.JacksonResources;
import discord4j.discordjson.Id;
import discord4j.discordjson.json.ImmutableEmbedData;
import discord4j.discordjson.possible.Possible;
import io.quarkus.deployment.builditem.CombinedIndexBuildItem;
import io.quarkus.deployment.builditem.nativeimage.ReflectiveClassBuildItem;
import io.quarkus.deployment.builditem.nativeimage.ReflectiveMethodBuildItem;

/**
 * Asks Jackson, for every payload type of the library, which methods it calls. One that is not registered is a
 * payload the native image cannot read or write while the JVM image can. One registered for nothing keeps code in
 * the binary that nobody calls: the generated types hold more copy methods than getters.
 */
class DiscordPayloadReflectionTest {

    private static final ObjectMapper MAPPER = JacksonResources.create().getObjectMapper();

    private static final String LIBRARY = "discord4j.discordjson.";
    private static final Set<String> TYPES = new TreeSet<>();
    private static final Set<String> ALL_METHODS = new HashSet<>();
    private static final Set<String> METHODS = new HashSet<>();

    @BeforeAll
    static void register() throws IOException, URISyntaxException {
        CombinedIndexBuildItem index = mock(CombinedIndexBuildItem.class);
        when(index.getIndex()).thenReturn(Index.of(jarOf(ImmutableEmbedData.class), jarOf(Id.class)));
        List<ReflectiveClassBuildItem> classes = new ArrayList<>();
        List<ReflectiveMethodBuildItem> methods = new ArrayList<>();
        new DiscordProcessor().registerDiscordPayloads(index, classes::add, methods::add);

        for (ReflectiveClassBuildItem item : classes) {
            item.getClassNames().stream().filter(name -> name.startsWith(LIBRARY) && item.isFields()).forEach(name -> {
                TYPES.add(name);
                assertTrue(item.isConstructors(), name + " is created by Jackson");
                if (item.isMethods()) {
                    ALL_METHODS.add(name);
                }
            });
        }
        methods.forEach(item -> METHODS.add(signature(item.getDeclaringClass(), item.getName(), item.getParams())));
    }

    @Test
    void everyMethodJacksonCallsOnAPayloadIsRegistered() throws ClassNotFoundException {
        Set<String> missing = new TreeSet<>();
        int called = 0;
        for (String type : TYPES) {
            for (Method method : calledByJackson(Class.forName(type, false, getClass().getClassLoader()))) {
                called++;
                if (!registered(method)) {
                    missing.add(method.toString());
                }
            }
        }
        assertTrue(TYPES.size() > 600, "only " + TYPES.size() + " payload types were found");
        assertTrue(called > 3000, "only " + called + " methods were checked");
        assertEquals(Set.of(), missing);
    }

    /** The value types live in another jar than the payloads, which is how {@link Id} was once left out. */
    @Test
    void everyLibraryTypeAPayloadHoldsIsRegistered() throws ClassNotFoundException {
        Set<String> missing = new TreeSet<>();
        for (String type : TYPES) {
            JavaType javaType = MAPPER.constructType(Class.forName(type, false, getClass().getClassLoader()));
            for (BeanPropertyDefinition property : MAPPER.getSerializationConfig().introspect(javaType).findProperties()) {
                collectUnregistered(property.getPrimaryType(), missing);
            }
        }
        assertEquals(Set.of(), missing);
    }

    @Test
    void aMethodJacksonNeverCallsIsNotRegistered() throws NoSuchMethodException {
        assertFalse(registered(ImmutableEmbedData.class.getMethod("withTitle", String.class)));
        assertFalse(registered(ImmutableEmbedData.class.getMethod("equals", Object.class)));
        assertFalse(registered(ImmutableEmbedData.class.getMethod("hashCode")));
    }

    /**
     * A payload is written through its getters and read through setters and creators. A {@code $Json} type is only
     * read: its getters throw. A getter counts for reading when the property has nothing else to set it with.
     */
    private static Set<Method> calledByJackson(Class<?> type) {
        JavaType javaType = MAPPER.constructType(type);
        Set<Method> methods = new HashSet<>();
        if (!type.getName().endsWith("$Json")) {
            BeanDescription written = MAPPER.getSerializationConfig().introspect(javaType);
            written.findProperties().forEach(property -> add(methods, property.getGetter()));
            add(methods, written.findJsonValueAccessor());
            add(methods, written.findAnyGetter());
        }
        DeserializationConfig config = MAPPER.getDeserializationConfig();
        BeanDescription read = config.introspect(javaType);
        for (BeanPropertyDefinition property : read.findProperties()) {
            add(methods, property.hasSetter() ? property.getSetter() : property.getGetter());
        }
        add(methods, read.findAnySetterAccessor());
        for (AnnotatedMethod factory : read.getFactoryMethods()) {
            if (config.getAnnotationIntrospector().findCreatorAnnotation(config, factory) != null) {
                add(methods, factory);
            }
        }
        return methods;
    }

    /** Interfaces and abstract types are left out: the generated class that implements them is what Jackson uses. */
    private static void collectUnregistered(JavaType type, Set<String> missing) {
        if (type == null) {
            return;
        }
        String name = type.getRawClass().getName();
        if (name.startsWith(LIBRARY) && type.isConcrete() && type.getRawClass() != Possible.class
                && !TYPES.contains(name)) {
            missing.add(name);
        }
        type.getBindings().getTypeParameters().forEach(held -> collectUnregistered(held, missing));
    }

    private static File jarOf(Class<?> type) throws URISyntaxException {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toFile();
    }

    private static void add(Set<Method> methods, AnnotatedMember member) {
        if (member instanceof AnnotatedMethod method && TYPES.contains(method.getDeclaringClass().getName())) {
            methods.add(method.getAnnotated());
        }
    }

    private static boolean registered(Method method) {
        String type = method.getDeclaringClass().getName();
        return ALL_METHODS.contains(type) || METHODS.contains(signature(type, method.getName(),
                Arrays.stream(method.getParameterTypes()).map(Class::getName).toArray(String[]::new)));
    }

    private static String signature(String type, String name, String[] parameters) {
        return type + "#" + name + Arrays.toString(parameters);
    }
}
