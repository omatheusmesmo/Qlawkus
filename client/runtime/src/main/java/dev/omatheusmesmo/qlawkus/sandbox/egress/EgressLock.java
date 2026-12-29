package dev.omatheusmesmo.qlawkus.sandbox.egress;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher.LauncherException;
import io.quarkus.logging.Log;

/**
 * The rule of the kernel that leaves commands the loopback interface and nothing else, so that the proxy is their only
 * way out. The images carry a script that loads it, which needs the {@code NET_ADMIN} capability.
 *
 * <p>
 * Whether the rule holds is measured and never assumed, because it can also be loaded from outside the container. A
 * command and the agent both connect to an address where nobody answers. With the rule the command is turned away at
 * once while the agent waits in vain. Any other pair of results counts as no rule.
 */
@ApplicationScoped
class EgressLock {

    static final Path SCRIPT = Path.of("/usr/local/sbin/qlawkus-egress-lock");

    /** An address set aside for documentation, which no network routes. */
    private static final String NOBODY = "192.0.2.1";

    private static final int PORT = 80;

    private static final int PATIENCE_SECONDS = 1;

    private static final int COULD_NOT_CONNECT = 7;

    private static final int NOT_RUN = -1;

    private static final long PROCESS_SECONDS = 10;

    private final RunAsLauncher runAs;

    private final InetSocketAddress nobody;

    @Inject
    EgressLock(RunAsLauncher runAs) {
        this(runAs, new InetSocketAddress(NOBODY, PORT));
    }

    EgressLock(RunAsLauncher runAs, InetSocketAddress nobody) {
        this.runAs = runAs;
        this.nobody = nobody;
    }

    /** Loads the rule when the image has the script, and says whether it holds. */
    boolean engage() {
        if (Files.isExecutable(SCRIPT) && exitCode(List.of(RunAsLauncher.SUDO_PATH, "-n", SCRIPT.toString())) != 0) {
            Log.debug("The egress rule was not loaded: the container has no NET_ADMIN capability");
        }
        return holds(commandResult(), this::agentWaitsInVain);
    }

    /** Only the agent's own wait tells a rule for commands from a container without a network. */
    static boolean holds(int commandResult, BooleanSupplier agentWaitsInVain) {
        return commandResult == COULD_NOT_CONNECT && agentWaitsInVain.getAsBoolean();
    }

    int commandResult() {
        String url = "http://" + nobody.getHostString() + ":" + nobody.getPort() + "/";
        try {
            return exitCode(runAs.command(List.of("curl", "--silent", "--noproxy", "*", "--output", "/dev/null",
                    "--connect-timeout", Integer.toString(PATIENCE_SECONDS), url)));
        } catch (LauncherException noCommands) {
            return NOT_RUN;
        }
    }

    private boolean agentWaitsInVain() {
        try (Socket socket = new Socket()) {
            socket.connect(nobody, PATIENCE_SECONDS * 1000);
            return false;
        } catch (SocketTimeoutException inVain) {
            return true;
        } catch (IOException turnedAway) {
            return false;
        }
    }

    /** Never with an empty environment: sudo 1.9.16 crashes on one. */
    private int exitCode(List<String> command) {
        try {
            ProcessBuilder builder = new ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD);
            builder.environment().clear();
            builder.environment().putAll(runAs.environment());
            Process process = builder.start();
            if (!process.waitFor(PROCESS_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return NOT_RUN;
            }
            return process.exitValue();
        } catch (IOException notStarted) {
            return NOT_RUN;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return NOT_RUN;
        }
    }
}
