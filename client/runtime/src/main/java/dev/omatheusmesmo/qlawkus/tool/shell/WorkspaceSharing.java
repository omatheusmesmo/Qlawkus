package dev.omatheusmesmo.qlawkus.tool.shell;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Set;

/**
 * Shares an existing workspace with the run-as group: a volume created before commands ran as another
 * user holds files only the agent can write. The group gets exactly what the owner has, so nothing
 * becomes accessible that the owner could not already do, and entries kept owner-only stay private.
 *
 * <p>
 * Links are never followed, and the walk changes a directory only after its content, so no directory
 * is writable by the run-as user while the entries in it are still being changed. The workspace itself
 * comes last, which makes an interrupted walk start again on the next boot.
 */
final class WorkspaceSharing {

    private static final int GROUP_AND_OTHER = 0_077;

    private static final int PERMISSIONS = 0_777;

    private static final int SET_GROUP_ID = 0_2000;

    private static final int STICKY = 0_1000;

    record Result(int shared, int left) {
    }

    private WorkspaceSharing() {
    }

    static Result share(Path workspace, int group, Set<Path> excluded) throws IOException {
        Walk walk = new Walk(workspace, group, excluded);
        Files.walkFileTree(workspace, walk);
        return new Result(walk.shared, walk.left);
    }

    private static final class Walk extends SimpleFileVisitor<Path> {

        private final Path workspace;

        private final int group;

        private final Set<Path> excluded;

        private int shared;

        private int left;

        private Walk(Path workspace, int group, Set<Path> excluded) {
            this.workspace = workspace;
            this.group = group;
            this.excluded = excluded;
        }

        @Override
        public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) throws IOException {
            if (excluded.contains(directory) || !directory.equals(workspace) && isPrivate(directory)) {
                return FileVisitResult.SKIP_SUBTREE;
            }
            return FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
            if (!attributes.isRegularFile() || excluded.contains(file)) {
                return FileVisitResult.CONTINUE;
            }
            try {
                if (!isPrivate(file) && (int) Files.getAttribute(file, "unix:nlink", LinkOption.NOFOLLOW_LINKS) == 1) {
                    give(file, false);
                }
            } catch (IOException e) {
                left++;
            }
            return FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult postVisitDirectory(Path directory, IOException failure) {
            try {
                if (failure != null) {
                    throw failure;
                }
                give(directory, true);
            } catch (IOException e) {
                left++;
            }
            return FileVisitResult.CONTINUE;
        }

        @Override
        public FileVisitResult visitFileFailed(Path file, IOException failure) {
            left++;
            return FileVisitResult.CONTINUE;
        }

        private static boolean isPrivate(Path path) throws IOException {
            return (mode(path) & GROUP_AND_OTHER) == 0;
        }

        private static int mode(Path path) throws IOException {
            return (int) Files.getAttribute(path, "unix:mode", LinkOption.NOFOLLOW_LINKS);
        }

        private void give(Path path, boolean directory) throws IOException {
            int current = mode(path);
            int owner = current >> 6 & 7;
            int wanted = current & PERMISSIONS & ~0_070 | owner << 3;
            if (directory) {
                wanted |= current & STICKY | SET_GROUP_ID;
            }
            boolean grouped = (int) Files.getAttribute(path, "unix:gid", LinkOption.NOFOLLOW_LINKS) == group;
            if (grouped && wanted == (current & 0_7777)) {
                return;
            }
            if (!grouped) {
                Files.setAttribute(path, "unix:gid", group, LinkOption.NOFOLLOW_LINKS);
            }
            Files.setAttribute(path, "unix:mode", wanted, LinkOption.NOFOLLOW_LINKS);
            shared++;
        }
    }
}
