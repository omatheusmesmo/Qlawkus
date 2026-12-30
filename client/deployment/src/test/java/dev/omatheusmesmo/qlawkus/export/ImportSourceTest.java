package dev.omatheusmesmo.qlawkus.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.omatheusmesmo.qlawkus.export.ImportSource.Limits;

class ImportSourceTest {

    @TempDir
    Path directory;

    @ParameterizedTest
    @ValueSource(strings = { "../soul.md", "facts/../../soul.md", "/etc/soul.md", "facts//soul.md", "facts/./soul.md",
            "facts\\soul.md", "../facts/" })
    void aPathThatCouldLeaveTheDirectoryIsRefused(String name) throws IOException {
        assertRefused("not safe", Limits.DEFAULT, name, "");
    }

    @Test
    void twoEntriesWithOneNameAreRefused() throws IOException {
        Path file = Archives.of(directory, "facts/a.json", "{}", "facts/b.json", "{}");
        String bytes = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
        Files.write(file, bytes.replace("facts/b.json", "facts/a.json").getBytes(StandardCharsets.ISO_8859_1));

        assertTrue(refusal(file, Limits.DEFAULT).contains("same name"));
    }

    @Test
    void whatItUnpacksToIsCountedAndNotBelieved() throws IOException {
        String zeros = "0".repeat(100_000);
        assertRefused("too large", new Limits(10, 50_000, 1_000_000), "facts/a.txt", zeros);
        assertRefused("too large", new Limits(10, 200_000, 150_000), "facts/a.txt", zeros, "facts/b.txt", zeros);
        assertRefused("more than 2 entries", new Limits(2, 1_000, 1_000), "a", "", "b", "");

        Path file = Archives.of(directory, "facts/a.txt", zeros);
        String bytes = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
        String real = littleEndian(zeros.length());
        assertTrue(bytes.contains(real));
        Files.write(file, bytes.replace(real, littleEndian(10)).getBytes(StandardCharsets.ISO_8859_1));
        String refusal = refusal(file, new Limits(10, 50_000, 1_000_000));
        assertTrue(refusal.contains("too large") || refusal.contains("damaged"), refusal);
    }

    @Test
    void onlyAWholeArchiveOfAFormatThisReleaseKnowsIsRead() throws IOException {
        assertRefused("format version 2 and this release reads up to 1", Limits.DEFAULT, "manifest.json",
                "{\"formatVersion\":2}");
        assertRefused("no format version", Limits.DEFAULT, "manifest.json", "{}");
        assertRefused("not JSON", Limits.DEFAULT, "manifest.json", "{");
        assertTrue(refusal(Files.writeString(directory.resolve("note.txt"), "hello"), Limits.DEFAULT)
                .contains("not a zip archive"));

        Path file = Archives.of(directory);
        String bytes = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
        Files.write(file, bytes.replace("manifest.json", "manifest.jsoX").getBytes(StandardCharsets.ISO_8859_1));
        assertTrue(refusal(file, Limits.DEFAULT).contains("no manifest.json"));
    }

    @Test
    void aFolderThatAnotherToolAddedDoesNoHarm() throws IOException {
        try (ImportSource source = ImportSource.open(Archives.of(directory, "facts/", "", "facts/facts.jsonl",
                "{\"text\":\"a\"}\n\n{\"text\":\"b\"}"), Limits.DEFAULT)) {
            assertEquals(Set.of("facts/facts.jsonl", "manifest.json"), source.names());
            assertEquals(2, ImportEntries.of(source, "facts").jsonLines("facts.jsonl").size());
            assertTrue(ImportEntries.of(source, "facts").text("other").isEmpty());
        }
    }

    private static String littleEndian(int number) {
        return new String(new char[] { (char) (number & 0xff), (char) (number >> 8 & 0xff), (char) (number >> 16 & 0xff),
                (char) (number >> 24 & 0xff) });
    }

    private void assertRefused(String reason, Limits limits, String... entries) throws IOException {
        String refusal = refusal(Archives.of(directory, entries), limits);
        assertTrue(refusal.contains(reason), refusal);
    }

    private static String refusal(Path file, Limits limits) {
        return assertThrows(ImportRefusedException.class, () -> ImportSource.open(file, limits)).getMessage();
    }
}
