package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.sun.jna.Native;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The native image is published for Linux on amd64 and arm64, so no other platform's library belongs in it. */
class NativeTerminalResourcesTest {

    private static final String CONFIG = "META-INF/native-image/resource-config.json";

    @Test
    void onlyTheLibrariesOfThePublishedPlatformsAreBundledFromJna() throws IOException {
        List<Pattern> included = includedByTheClient();
        try (JarFile jna = new JarFile(jnaJar())) {
            Set<String> bundled = jna.stream()
                    .filter(entry -> !entry.isDirectory())
                    .map(JarEntry::getName)
                    .filter(name -> included.stream().anyMatch(pattern -> pattern.matcher(name).matches()))
                    .collect(Collectors.toSet());

            assertEquals(Set.of("com/sun/jna/linux-x86-64/libjnidispatch.so",
                    "com/sun/jna/linux-aarch64/libjnidispatch.so"), bundled);
        }
    }

    private static String jnaJar() throws IOException {
        URL type = Native.class.getResource("Native.class");
        return ((JarURLConnection) type.openConnection()).getJarFile().getName();
    }

    private static List<Pattern> includedByTheClient() throws IOException {
        List<Pattern> patterns = new ArrayList<>();
        for (URL config : Native.class.getClassLoader().resources(CONFIG).toList()) {
            if (!config.toString().contains("client/runtime") && !config.toString().contains("qlawkus-client")) {
                continue;
            }
            try (InputStream content = config.openStream()) {
                for (JsonNode include : JsonMapper.shared().readTree(content).path("resources").path("includes")) {
                    patterns.add(Pattern.compile(include.path("pattern").asString()));
                }
            }
        }
        return patterns;
    }
}
