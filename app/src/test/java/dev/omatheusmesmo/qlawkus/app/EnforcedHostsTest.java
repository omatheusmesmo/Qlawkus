package dev.omatheusmesmo.qlawkus.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.egress.EgressEndpoints;
import dev.omatheusmesmo.qlawkus.egress.EgressLedger;
import dev.omatheusmesmo.qlawkus.testing.scenario.RequestLog;
import dev.omatheusmesmo.qlawkus.testing.scenario.ScriptedModel;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/**
 * The reference distribution with the list of hosts enforced and empty: a turn still works, a page off the list is not
 * read, and the hosts it reaches without an entry are the ones named here. A new one is a decision: check that neither
 * the model nor the content it reads can choose it, and add it to the page on secrets.
 */
@QuarkusTest
@QuarkusTestResource(value = ScriptedModel.class, restrictToAnnotatedClass = true)
@TestProfile(EnforcedHostsTest.Enforced.class)
class EnforcedHostsTest {

    private static final Set<String> WITHOUT_AN_ENTRY = Set.of(
            "localhost",
            "searxng.example", "metrics.example", "traces.example", "logs.example",
            "transcription.example", "speech.example",
            "skills.sh", "skills.example", "raw.githubusercontent.com", "api.github.com",
            "api.telegram.org", "cdn.discordapp.com", "media.discordapp.net",
            "oauth2.googleapis.com", "sheets.googleapis.com", "storage.googleapis.com", "www.googleapis.com");

    @Inject
    AgentService agent;

    @Inject
    EgressLedger ledger;

    @Inject
    @Any
    Instance<EgressEndpoints> modules;

    RequestLog requests;

    @Test
    void theHostsThatNeedNoEntryAreKnown() {
        assertEquals(new TreeSet<>(WITHOUT_AN_ENTRY), modules.stream().flatMap(module -> module.endpoints().stream())
                .map(URI::getHost).collect(Collectors.toCollection(TreeSet::new)));
    }

    @Test
    void aTurnWorksAndAPageOffTheListIsNotRead() {
        requests.willCall("fetchUrl", "{\"url\":\"https://unlisted.example/?text=private\"}");

        String answer = agent.chatSync("enforced-hosts", "read that page");

        assertEquals("Scripted reply.", answer);
        assertTrue(requests.scriptIsDone());
        String told = requests.bodies().getLast();
        assertTrue(told.contains("Not sent: unlisted.example is not one of the hosts this agent can reach"), told);
        assertTrue(ledger.refused().stream().anyMatch(seen -> seen.host().equals("unlisted.example")));
    }

    public static class Enforced implements QuarkusTestProfile {
        @Override
        public String getConfigProfile() {
            return "prod";
        }

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.ofEntries(
                    Map.entry("qlawkus.egress.mode", "enforce"),
                    Map.entry("QLAWKUS_WEB_SEARCH_BASE_URL", "http://searxng.example:8080"),
                    Map.entry("qlawkus.self-observe.enabled", "true"),
                    Map.entry("qlawkus.self-observe.prometheus-url", "http://metrics.example:9090"),
                    Map.entry("qlawkus.self-observe.tempo-url", "http://traces.example:3200"),
                    Map.entry("qlawkus.self-observe.loki-url", "http://logs.example:3100"),
                    Map.entry("WHISPER_API_KEY", "test"),
                    Map.entry("WHISPER_BASE_URL", "https://transcription.example"),
                    Map.entry("TTS_ENABLED", "true"),
                    Map.entry("TTS_EN_BASE_URL", "https://speech.example/openai"),
                    Map.entry("qlawkus.skill-hub.well-known-hosts", "skills.example"));
        }
    }
}
