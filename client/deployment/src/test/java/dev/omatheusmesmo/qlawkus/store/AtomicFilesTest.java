package dev.omatheusmesmo.qlawkus.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AtomicFilesTest {

    @TempDir
    Path directory;

    @Test
    void replacesTheFileAndLeavesNothingBesideIt() throws IOException {
        Path file = directory.resolve("state").resolve("pairs.json");

        AtomicFiles.write(file, "old");
        AtomicFiles.write(file, "new");

        assertEquals("new", Files.readString(file));
        try (var files = Files.list(file.getParent())) {
            assertEquals(List.of(file), files.toList());
        }
    }

    @Test
    void namesTheFileThatCannotBeWritten() throws IOException {
        Path file = Files.writeString(directory.resolve("taken"), "").resolve("pairs.json");

        UncheckedIOException failure = assertThrows(UncheckedIOException.class, () -> AtomicFiles.write(file, "new"));

        assertEquals("Cannot write " + file, failure.getMessage());
    }
}
