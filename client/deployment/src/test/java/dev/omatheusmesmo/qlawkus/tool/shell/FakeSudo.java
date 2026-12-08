package dev.omatheusmesmo.qlawkus.tool.shell;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

/**
 * A stand-in for {@code sudo} that runs on a machine with one user: it records its arguments, drops the
 * {@code -n -u <user>} prefix and runs the rest as the current user, as a parent that waits (the way
 * {@code sudo} does) rather than by replacing itself. Tests use it to check the exact command line the
 * launcher builds and what it does when {@code sudo} refuses.
 */
final class FakeSudo {

    private FakeSudo() {
    }

    static Path working(Path directory, Path log) throws IOException {
        return write(directory, "fake-sudo", """
                #!/bin/sh
                printf '%%s\\n' "$*" >> '%s'
                [ "$1" = "-n" ] && shift
                [ "$1" = "-u" ] && shift 2
                "$@"
                exit $?
                """.formatted(log));
    }

    /** Works like {@link #working} but writes a warning first, as {@code sudo} does for an unknown host name. */
    static Path warning(Path directory) throws IOException {
        return write(directory, "warning-sudo", """
                #!/bin/sh
                echo 'sudo: unable to resolve host box: Temporary failure in name resolution' >&2
                [ "$1" = "-n" ] && shift
                [ "$1" = "-u" ] && shift 2
                "$@"
                exit $?
                """);
    }

    /** Prints {@code output} whatever it is asked to run. */
    static Path answering(Path directory, String output) throws IOException {
        return write(directory, "answering-sudo", """
                #!/bin/sh
                echo '%s'
                """.formatted(output));
    }

    /** Runs commands like {@link #working} but only records a kill, so the members it names stay alive. */
    static Path ignoringKills(Path directory, Path log) throws IOException {
        return write(directory, "kill-ignoring-sudo", """
                #!/bin/sh
                printf '%%s\\n' "$*" >> '%s'
                case "$*" in *"kill -KILL"*) exit 0 ;; esac
                [ "$1" = "-n" ] && shift
                [ "$1" = "-u" ] && shift 2
                "$@"
                exit $?
                """.formatted(log));
    }

    /** Runs kills like {@link #working} but records its own pid and hangs for any other command. */
    static Path hanging(Path directory, Path pidFile) throws IOException {
        return write(directory, "hanging-sudo", """
                #!/bin/sh
                case "$*" in *"kill -KILL"*)
                  [ "$1" = "-n" ] && shift
                  [ "$1" = "-u" ] && shift 2
                  "$@"
                  exit $? ;;
                esac
                echo $$ > '%s'
                exec sleep 300
                """.formatted(pidFile));
    }

    static Path refusing(Path directory, Path log, String message) throws IOException {
        return write(directory, "refusing-sudo", """
                #!/bin/sh
                printf '%%s\\n' "$*" >> '%s'
                echo '%s' >&2
                exit 1
                """.formatted(log, message));
    }

    static List<String> invocations(Path log) throws IOException {
        return Files.exists(log) ? Files.readAllLines(log) : List.of();
    }

    private static Path write(Path directory, String name, String content) throws IOException {
        Path script = directory.resolve(name);
        Files.writeString(script, content);
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
        return script;
    }
}
