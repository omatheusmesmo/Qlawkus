package dev.omatheusmesmo.qlawkus.export;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ZipExportSinkTest {

    private static final String SECRET = "a \"quoted\" secret";

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ZipOutputStream zip = new ZipOutputStream(out);
    private final ZipExportSink sink = new ZipExportSink(zip, "part", text -> text.replace(SECRET, "[redacted]"));

    @Test
    void aSecretIsMaskedInsideJsonHoweverItIsEscaped() throws IOException {
        ObjectNode document = JsonMapper.shared().createObjectNode().put("number", 7);
        document.putObject("deep").putArray("list").add("before " + SECRET + " after");

        sink.json("one.json", document);
        sink.jsonLines("many.jsonl", List.of(document, JsonMapper.shared().createObjectNode().put("text", "clean")));

        Map<String, byte[]> entries = entries();
        assertEquals("{\"number\":7,\"deep\":{\"list\":[\"before [redacted] after\"]}}",
                JsonMapper.shared().readTree(entries.get("part/one.json")).toString());
        assertEquals("""
                {"number":7,"deep":{"list":["before [redacted] after"]}}
                {"text":"clean"}
                """, new String(entries.get("part/many.jsonl"), StandardCharsets.UTF_8));
        assertEquals(List.of("part/one.json", "part/many.jsonl"), sink.masked());
    }

    @Test
    void aFileIsMaskedWhenItIsTextAndLeftOutWhenItIsNot() throws IOException {
        byte[] picture = { (byte) 0x89, 'P', 'N', 'G', (byte) 0xff };
        ByteArrayOutputStream withSecret = new ByteArrayOutputStream();
        withSecret.write(picture);
        withSecret.write(SECRET.getBytes(StandardCharsets.UTF_8));

        sink.file("run.sh", ("echo " + SECRET + " é").getBytes(StandardCharsets.UTF_8));
        sink.file("logo.png", picture);
        sink.file("dump.bin", withSecret.toByteArray());

        Map<String, byte[]> entries = entries();
        assertEquals("echo [redacted] é", new String(entries.get("part/run.sh"), StandardCharsets.UTF_8));
        assertArrayEquals(picture, entries.get("part/logo.png"));
        assertEquals(List.of("part/dump.bin"), sink.leftOut());
        assertEquals(2, sink.entries());
    }

    @Test
    void anEntryNeverLeadsOutOfItsPart() throws IOException {
        for (String path : List.of("../soul.md", "/etc/passwd", "a/../../b", "a\\b", "a//b", "./a", "")) {
            sink.text(path, "text");
        }

        assertEquals(Map.of(), entries());
        assertEquals(7, sink.leftOut().size());
    }

    @Test
    void nothingToListIsNoEntry() throws IOException {
        sink.jsonLines("facts.jsonl", List.of());

        assertEquals(0, sink.entries());
    }

    private Map<String, byte[]> entries() throws IOException {
        zip.finish();
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream written = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (var entry = written.getNextEntry(); entry != null; entry = written.getNextEntry()) {
                entries.put(entry.getName(), written.readAllBytes());
            }
        }
        return entries;
    }
}
