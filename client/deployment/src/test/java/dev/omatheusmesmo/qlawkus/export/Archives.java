package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Archives for the tests of the import. */
final class Archives {

    static final String MANIFEST = "{\"formatVersion\":1}";

    private Archives() {
    }

    /** A whole archive with these entries, name and content by turns. */
    static Path of(Path directory, String... entries) throws IOException {
        Map<String, String> all = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) {
            all.put(entries[i], entries[i + 1]);
        }
        all.putIfAbsent(ExportService.MANIFEST, MANIFEST);
        return written(directory, all);
    }

    /** The files of another agent, name and content by turns. */
    static Path foreign(Path directory, String... entries) throws IOException {
        Map<String, String> all = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) {
            all.put(entries[i], entries[i + 1]);
        }
        return written(directory, all);
    }

    private static Path written(Path directory, Map<String, String> all) throws IOException {
        Path file = Files.createTempFile(directory, "archive", ".zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            for (Map.Entry<String, String> entry : all.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return file;
    }
}
