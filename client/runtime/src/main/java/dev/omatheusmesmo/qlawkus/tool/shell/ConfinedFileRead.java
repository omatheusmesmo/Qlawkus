package dev.omatheusmesmo.qlawkus.tool.shell;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.StandardOpenOption;
import java.util.Set;

/** Opens absolute, lexically validated paths without following symlink components. */
public final class ConfinedFileRead {

    private static final Path FILESYSTEM_ROOT = Path.of("/");

    private ConfinedFileRead() {
    }

    /** Anchored handles prevent a parent directory swapped for a symlink from redirecting a content read. */
    public static InputStream open(Path path, Runnable beforeDirectory) throws IOException {
        try (DirectoryStream<Path> root = Files.newDirectoryStream(FILESYSTEM_ROOT)) {
            if (!(root instanceof SecureDirectoryStream<Path> directory)) {
                throw new IOException("Filesystem does not support secure directory access");
            }
            return open(directory, FILESYSTEM_ROOT.relativize(path), beforeDirectory);
        }
    }

    private static InputStream open(SecureDirectoryStream<Path> directory, Path relative, Runnable beforeDirectory)
            throws IOException {
        int names = relative.getNameCount();
        if (names == 1) {
            return Channels.newInputStream(directory.newByteChannel(relative,
                    Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)));
        }
        beforeDirectory.run();
        try (SecureDirectoryStream<Path> child = directory.newDirectoryStream(relative.getName(0),
                LinkOption.NOFOLLOW_LINKS)) {
            return open(child, relative.subpath(1, names), beforeDirectory);
        }
    }
}
