package dev.omatheusmesmo.qlawkus.sandbox.egress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.ops.security.SecurityCheck;
import dev.omatheusmesmo.qlawkus.sandbox.egress.EgressConfig.Mode;
import dev.omatheusmesmo.qlawkus.sandbox.egress.EgressStartup.Reach;
import dev.omatheusmesmo.qlawkus.tool.shell.ConversationTokens;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher.LauncherException;
import io.quarkus.runtime.StartupEvent;

class EgressStartupTest {

    private record Settings(Mode mode, List<String> allow) implements EgressConfig {
    }

    private static final List<String> LIST = List.of("allowed.example");

    private final RunAsLauncher runAs = new RunAsLauncher(Optional.of("agentdev"), "qlawkus", "/usr/bin/sudo", Map.of(),
            user -> Optional.of("/home/" + user));

    private EgressStartup startup;

    @AfterEach
    void stop() {
        if (startup != null) {
            startup.stop();
        }
    }

    private Optional<Reach> start(Mode mode, List<String> allow, boolean locked, RunAsLauncher launcher) {
        startup = new EgressStartup(new Settings(mode, allow), launcher, new ConversationTokens(),
                new EgressLock(launcher) {
                    @Override
                    boolean engage() {
                        return locked;
                    }
                });
        startup.onStart(new StartupEvent());
        return startup.reach();
    }

    private Optional<String> finding(RunAsLauncher launcher) {
        SecurityCheck check = new EgressSecurityChecks(startup, launcher).checks().getFirst();
        return check.finding().get();
    }

    private boolean pointedAtAProxy() {
        runAs.command(List.of("true"));
        return runAs.environment().keySet().stream().anyMatch(name -> name.toUpperCase(Locale.ROOT).contains("PROXY"));
    }

    @Test
    void commandsArePointedAtAProxyThatStopsWithTheAgent() throws Exception {
        assertEquals(Optional.of(Reach.LIST_BY_CONVENTION), start(Mode.ALLOWLIST, LIST, false, runAs));

        URI proxy = URI.create(runAs.environment().get("HTTPS_PROXY"));
        assertEquals(403, ask(proxy));
        assertEquals(Optional.of("reach=every-host-around-the-proxy"), finding(runAs));

        startup.stop();
        assertThrows(IOException.class, () -> ask(proxy));
    }

    @Test
    void theAutomaticModeKeepsToTheListOnlyWhenTheKernelDoes() {
        assertEquals(Optional.of(Reach.ANYWHERE), start(Mode.AUTO, LIST, false, runAs));
        assertFalse(pointedAtAProxy());
        assertEquals(Optional.of("reach=every-host"), finding(runAs));

        assertEquals(Optional.of(Reach.LIST_ONLY), start(Mode.AUTO, LIST, true, runAs));
        assertTrue(pointedAtAProxy());
        assertEquals(Optional.empty(), finding(runAs));
    }

    @Test
    void theEnforcedModeRunsNoCommandWithoutTheRule() {
        assertEquals(Optional.of(Reach.LIST_ONLY), start(Mode.ENFORCED, LIST, true, runAs));
        assertTrue(pointedAtAProxy());
        startup.stop();

        start(Mode.ENFORCED, LIST, false, runAs);
        LauncherException refused = assertThrows(LauncherException.class, () -> runAs.command(List.of("true")));
        assertTrue(refused.getMessage().contains("--cap-add NET_ADMIN"), refused.getMessage());
    }

    @Test
    void theOpenModeLooksAtNothing() {
        assertEquals(Optional.of(Reach.ANYWHERE), start(Mode.OPEN, List.of("not a host"), true, runAs));
        assertFalse(pointedAtAProxy());
        assertEquals(Optional.of("reach=every-host"), finding(runAs));
    }

    @Test
    void commandsThatRunAsTheAgentCannotBeKeptToAList() {
        RunAsLauncher off = RunAsLauncher.disabled();
        assertEquals(Optional.of(Reach.ANYWHERE), start(Mode.AUTO, LIST, true, off));
        assertEquals(Optional.of(Reach.ANYWHERE), start(Mode.ALLOWLIST, LIST, true, off));
        assertEquals(Optional.empty(), finding(off));

        assertThrows(IllegalStateException.class, () -> start(Mode.ENFORCED, LIST, true, off));
    }

    @Test
    void anEntryThatIsNotAHostStopsTheStart() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> start(Mode.AUTO, List.of("*.com"), false, runAs));
        assertTrue(refused.getMessage().contains("*.com"), refused.getMessage());
    }

    private static int ask(URI proxy) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newBuilder()
                .proxy(ProxySelector.of(new InetSocketAddress(proxy.getHost(), proxy.getPort()))).build()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://elsewhere.example/")).build(),
                    BodyHandlers.discarding()).statusCode();
        }
    }
}
