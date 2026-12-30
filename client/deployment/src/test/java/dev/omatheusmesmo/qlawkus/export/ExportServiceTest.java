package dev.omatheusmesmo.qlawkus.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.StreamSupport;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.config.CognitionConfig;
import dev.omatheusmesmo.qlawkus.tool.shell.ChildEnvironment;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfigBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ExportServiceTest {

    private static final String MODEL_KEY = "example-model-key-1";
    private static final String STORED = "example-stored-value-2";
    private static final String SHELL = "example-shell-value-3";

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    @Test
    void theManifestComesLastAndSaysWhatIsInTheArchive() throws IOException {
        service(part("tasks", false, "a.json"), part("facts", false, "b", "c"), part("history", true, "d"))
                .write(out, Set.of());

        Map<String, String> entries = entries();
        assertEquals(List.of("facts/b", "facts/c", "tasks/a.json", "manifest.json"), List.copyOf(entries.keySet()));
        JsonNode manifest = JsonMapper.shared().readTree(entries.get("manifest.json"));
        assertEquals(1, manifest.path("formatVersion").asInt());
        assertEquals("1.2.3", manifest.path("qlawkusVersion").asString());
        assertEquals("hybrid", manifest.path("backend").asString());
        assertEquals("facts", manifest.path("parts").path(0).path("name").asString());
        assertEquals(2, manifest.path("parts").path(0).path("entries").asInt());
    }

    @Test
    void aPartWithPrivateTextIsThereOnlyWhenAskedFor() throws IOException {
        ExportService service = service(part("facts", false, "a"), part("history", true, "d"));

        assertEquals(Set.of("history"), service.onlyWhenAsked());
        service.write(out, List.of("history"));

        assertEquals(List.of("facts/a", "history/d", "manifest.json"), List.copyOf(entries().keySet()));
    }

    @Test
    void noSecretLeavesWhereverItIsConfigured() throws IOException {
        service(new Part("facts", false, sink -> {
            sink.text("a", "The key is " + MODEL_KEY + ", the other " + STORED + " and " + SHELL);
            sink.text("b", "ghp_" + "a".repeat(36));
            sink.text("c", "clean");
        })).write(out, Set.of());

        Map<String, String> entries = entries();
        assertEquals("The key is [redacted], the other [redacted] and [redacted]", entries.get("facts/a"));
        assertEquals("[redacted]", entries.get("facts/b"));
        JsonNode manifest = JsonMapper.shared().readTree(entries.get("manifest.json"));
        assertEquals(List.of("qlawkus.embedding.api-key", "some.stored.name"), texts(manifest.path("secretSettings")));
        assertEquals(List.of("facts/a", "facts/b"), texts(manifest.path("masked")));
    }

    @Test
    void anArchiveThatFailedHasNoManifest() {
        ExportService service = service(part("facts", false, "a"), new Part("tasks", false, sink -> {
            throw new IOException("disk");
        }));

        assertThrows(IOException.class, () -> service.write(out, Set.of()));
        assertFalse(out.toString(StandardCharsets.ISO_8859_1).contains("manifest.json"));
    }

    private static ExportService service(ExportPart... parts) {
        CognitionConfig cognition = mock(CognitionConfig.class);
        when(cognition.backend()).thenReturn(CognitionConfig.Backend.HYBRID);
        ChildEnvironment environment = mock(ChildEnvironment.class);
        when(environment.configuredSecrets()).thenReturn(Map.of("TOKEN", SHELL));
        InstanceSecrets secrets = new InstanceSecrets(new SmallRyeConfigBuilder().withSources(
                new PropertiesConfigSource(Map.of("qlawkus.embedding.api-key", MODEL_KEY, "qlawkus.brand.name", "Example"),
                        "application", 250),
                new PropertiesConfigSource(Map.of("some.stored.name", STORED), "QlawkusKeystoreSecrets", 350))
                .build());
        return new ExportService(List.of(parts), secrets, new SecretRedactor(environment), cognition, "1.2.3");
    }

    private static ExportPart part(String name, boolean onlyWhenAsked, String... paths) {
        return new Part(name, onlyWhenAsked, sink -> {
            for (String path : paths) {
                sink.text(path, "text");
            }
        });
    }

    private static List<String> texts(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false).map(JsonNode::asString).toList();
    }

    private Map<String, String> entries() throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        try (ZipInputStream written = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (var entry = written.getNextEntry(); entry != null; entry = written.getNextEntry()) {
                entries.put(entry.getName(), new String(written.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return entries;
    }

    private interface Writing {
        void to(ExportSink sink) throws IOException;
    }

    private record Part(String name, boolean onlyWhenAsked, Writing writing) implements ExportPart {
        @Override
        public void write(ExportSink sink) throws IOException {
            writing.to(sink);
        }
    }
}
