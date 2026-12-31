package dev.omatheusmesmo.qlawkus.store;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Writes a state file so that a reader, or a start after a crash, finds the old text or the new one, never a part. */
public final class AtomicFiles {

    private AtomicFiles() {
    }

    /**
     * Replaces the file through a temporary one beside it, and creates the directory when it is missing. A file system
     * that has no atomic move gets a plain one.
     *
     * @throws UncheckedIOException when the file cannot be written
     */
    public static void write(Path file, String text) {
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(temp, text);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write " + file, e);
        }
    }
}
