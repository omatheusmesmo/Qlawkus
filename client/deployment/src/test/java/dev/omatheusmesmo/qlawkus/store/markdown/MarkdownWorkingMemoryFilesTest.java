package dev.omatheusmesmo.qlawkus.store.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MarkdownWorkingMemoryFilesTest {

    @Test
    void purgeToleratesOnlyAMissingRoot(@TempDir Path tempDir) throws IOException {
        Path root = tempDir.resolve("working-memory");
        var files = new MarkdownWorkingMemoryFiles(root);

        assertEquals(0, files.deleteAll());

        Files.createFile(root);
        assertThrows(UncheckedIOException.class, files::deleteAll);
    }
}
