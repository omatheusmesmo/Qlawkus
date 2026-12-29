package dev.omatheusmesmo.qlawkus.sandbox.egress;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.tool.shell.ConversationTokens;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;
import io.quarkus.runtime.StartupEvent;

class EgressStartupTest {

    private record Settings(EgressConfig.Mode mode, List<String> allow) implements EgressConfig {
    }

    private static RunAsLauncher runAs() {
        return new RunAsLauncher(Optional.of("agentdev"), "qlawkus", "/usr/bin/sudo", Map.of(),
                user -> Optional.of("/home/" + user));
    }

    private static EgressStartup startup(EgressConfig.Mode mode, List<String> allow, RunAsLauncher runAs) {
        return new EgressStartup(new Settings(mode, allow), runAs, new ConversationTokens());
    }

    @Test
    void commandsArePointedAtAProxyThatStopsWithTheAgent() throws Exception {
        RunAsLauncher runAs = runAs();
        EgressStartup startup = startup(EgressConfig.Mode.ALLOWLIST, List.of("allowed.example"), runAs);
        startup.onStart(new StartupEvent());

        URI proxy = URI.create(runAs.environment().get("HTTPS_PROXY"));
        assertEquals(403, ask(proxy));

        startup.stop();
        assertThrows(IOException.class, () -> ask(proxy));
    }

    @Test
    void theOpenModeAndAnInstanceWithoutRunAsChangeNothing() {
        RunAsLauncher open = runAs();
        startup(EgressConfig.Mode.OPEN, List.of("not a host"), open).onStart(new StartupEvent());
        assertTrue(open.environment().keySet().stream().noneMatch(name -> name.toUpperCase(Locale.ROOT).contains("PROXY")));

        EgressStartup withoutRunAs = startup(EgressConfig.Mode.ALLOWLIST, List.of("allowed.example"),
                RunAsLauncher.disabled());
        withoutRunAs.onStart(new StartupEvent());
        withoutRunAs.stop();
    }

    @Test
    void anEntryThatIsNotAHostStopsTheStart() {
        EgressStartup startup = startup(EgressConfig.Mode.ALLOWLIST, List.of("*.com"), runAs());

        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> startup.onStart(new StartupEvent()));
        assertTrue(refused.getMessage().contains("*.com"), refused.getMessage());
    }

    private static int ask(URI proxy) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newBuilder()
                .proxy(ProxySelector.of(new InetSocketAddress(proxy.getHost(), proxy.getPort()))).build()) {
            return client
                    .send(HttpRequest.newBuilder(URI.create("http://elsewhere.example/")).build(), BodyHandlers.discarding())
                    .statusCode();
        }
    }
}
