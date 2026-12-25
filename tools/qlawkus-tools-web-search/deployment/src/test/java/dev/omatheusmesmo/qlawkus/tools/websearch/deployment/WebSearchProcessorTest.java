package dev.omatheusmesmo.qlawkus.tools.websearch.deployment;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarFile;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import dev.langchain4j.community.web.search.searxng.SearXNGWebSearchEngine;
import io.quarkus.deployment.builditem.nativeimage.ReflectiveClassBuildItem;

class WebSearchProcessorTest {
    private static final String PACKAGE_PATH = "dev/langchain4j/community/web/search/searxng/";
    private static final Set<String> NOT_JSON_TYPES = Set.of("SearXNGClient", "SearXNGWebSearchEngine", "Utils");

    @Test
    void everyJsonTypeOfTheSearxngClientIsRegisteredForNativeReflection() throws Exception {
        ReflectiveClassBuildItem registered = new WebSearchProcessor().searchResponse();
        Set<String> missing = new TreeSet<>(jsonTypes());
        missing.removeAll(registered.getClassNames());
        assertTrue(missing.isEmpty(), "not registered for reflection: " + missing);
    }

    @Test
    void theResponseAnswerEntryIsAmongTheRegisteredTypes() {
        ReflectiveClassBuildItem registered = new WebSearchProcessor().searchResponse();
        assertTrue(registered.getClassNames().contains(
                "dev.langchain4j.community.web.search.searxng.SearXNGResponse$Answer"));
    }

    private static Set<String> jsonTypes() throws URISyntaxException, IOException {
        File jar = new File(SearXNGWebSearchEngine.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        try (JarFile file = new JarFile(jar)) {
            List<String> names = file.stream()
                    .map(entry -> entry.getName())
                    .filter(name -> name.startsWith(PACKAGE_PATH) && name.endsWith(".class"))
                    .map(name -> name.substring(PACKAGE_PATH.length(), name.length() - ".class".length()))
                    .toList();
            return names.stream()
                    .filter(simple -> NOT_JSON_TYPES.stream().noneMatch(simple::startsWith))
                    .map(simple -> PACKAGE_PATH.replace('/', '.') + simple)
                    .collect(Collectors.toCollection(TreeSet::new));
        }
    }
}
