package dev.omatheusmesmo.qlawkus.it.markdown;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps the versioned Grafana dashboard honest against the metrics the agent really publishes. A
 * dashboard is a contract like a metric name is: a panel querying a series that was renamed does not
 * fail, it just goes quiet, and nobody notices until the day it was needed.
 *
 * <p>
 * Two directions are checked. Every series a panel queries must appear in a real scrape, so a
 * renamed meter or a wrong suffix breaks the build instead of a panel. And every Qlawkus meter must
 * be charted somewhere, so a new one cannot ship without the integrator seeing it. The scrape is
 * taken after one real turn, for the upstream meters, and after calling each {@link AgentMeters}
 * recording method once, because some meters only register on first use: a fallback, say, never
 * happens on a healthy turn.
 */
@QuarkusTest
@ConnectWireMock
class DashboardMetricsTest {

    private static final Path DASHBOARD = Path.of("..", "..", "examples", "observability", "grafana",
            "qlawkus-agent.json");
    /** A series name, not a label such as {@code gen_ai_token_type="input"}. */
    private static final Pattern SERIES = Pattern.compile("\\b(?:qlawkus|gen_ai|langchain4j)_[a-z0-9_]+\\b(?!!?=)");
    private static final Pattern SUFFIX = Pattern.compile("(_seconds)?(_total|_count|_sum|_max)?$");

    WireMock wiremock;

    @Inject
    AgentService agentService;

    @Inject
    AgentMeters meters;

    @Test
    void everySeriesAPanelQueriesIsPublished() throws IOException {
        Set<String> published = scrapeAfterExercisingEveryMeter();

        Set<String> missing = new TreeSet<>(queriedSeries());
        missing.removeAll(published);

        assertEquals(Set.of(), missing,
                "these panels would sit empty, since the agent publishes no such series");
    }

    @Test
    void everyQlawkusMeterIsCharted() throws IOException {
        Set<String> charted = queriedSeries().stream()
                .map(series -> SUFFIX.matcher(series).replaceFirst("").replace('_', '.'))
                .collect(Collectors.toSet());

        Set<String> uncharted = new TreeSet<>(qlawkusMeterNames());
        uncharted.removeAll(charted);

        assertEquals(Set.of(), uncharted, "a meter nobody charts is one the integrator never sees");
    }

    @Test
    void everyRatioPanelIsBoundedToOne() throws IOException {
        JsonNode dashboard = JsonMapper.builder().build().readTree(DASHBOARD.toFile());
        Set<String> unbounded = new TreeSet<>();
        for (JsonNode panel : dashboard.path("panels")) {
            JsonNode defaults = panel.path("fieldConfig").path("defaults");
            boolean ratio = "percentunit".equals(defaults.path("unit").asString());
            if (ratio && (defaults.path("min").asDouble(-1) != 0 || defaults.path("max").asDouble(-1) != 1)) {
                unbounded.add(panel.path("title").asString());
            }
        }

        assertEquals(Set.of(), unbounded,
                "an auto-scaled ratio axis draws a perfect 100% halfway up the panel, which reads as a drop");
    }

    private Set<String> queriedSeries() throws IOException {
        JsonNode dashboard = JsonMapper.builder().build().readTree(DASHBOARD.toFile());
        Set<String> series = new TreeSet<>();
        for (JsonNode expr : dashboard.findValues("expr")) {
            Matcher matcher = SERIES.matcher(expr.asString());
            while (matcher.find()) {
                series.add(matcher.group());
            }
        }
        assertFalse(series.isEmpty(), "the dashboard queries nothing, so there is nothing to check");
        return series;
    }

    private Set<String> scrapeAfterExercisingEveryMeter() {
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);
        agentService.chat("dashboard-metrics", "Say exactly: pong")
                .collect().asList().await().atMost(Duration.ofSeconds(30));
        Duration took = Duration.ofMillis(1);
        meters.retrieval(1, new double[] { 0.8 }, took);
        meters.embedFact(2, () -> {
        });
        meters.job("dashboard-probe", took, 1, true);
        meters.heartbeat("observed", took, true);
        meters.autonomySkipped("heartbeat");
        meters.messageHeld("heartbeat", "held");
        meters.spendRefused("heartbeat");
        meters.fallback(AgentMeters.SURFACE_CHAT, AgentMeters.TIER_SECONDARY);
        meters.fallback(AgentMeters.SURFACE_CHAT, AgentMeters.TIER_FALLBACK);
        meters.tool("dashboard-probe", took, ToolOutcome.OK);
        meters.toolQuarantined("dashboard-probe");
        meters.unknownTool();
        meters.turnCeiling("UPDATE");
        meters.shellJobStarted();
        meters.shellJobFinished("exited", Duration.ofSeconds(1));
        meters.turnGate("dashboard-probe", AgentMeters.GATE_PASS);
        meters.turnGateDuration("dashboard-probe", Duration.ofMillis(20));
        meters.skillExtraction("new");
        meters.store("FactStore", "markdown", "store", took, true);
        meters.approvalRequest(AgentMeters.APPROVAL_CREATED);
        meters.approvalDecision(AgentMeters.DECISION_APPROVED);
        meters.approvalExecution(AgentMeters.EXECUTION_EXECUTED);
        meters.approvalNeedsReview();
        meters.unattendedHold(AgentMeters.UNATTENDED_SOURCE_HEARTBEAT, AgentMeters.UNATTENDED_REASON_FLOOR);
        meters.exposureAsk("dashboard-probe");
        meters.canaryTrip("dashboard-probe");
        meters.redacted("dashboard-probe", 1);
        meters.egressRequest("dashboard-probe", true);
        meters.crewFinished(AgentMeters.CREW_DONE, took);
        meters.crewWorkerFinished(AgentMeters.WORKER_DONE, took);
        meters.crewWorkerTokens(100);
        meters.crewActive(this, ignored -> 0);
        meters.crewQueued(this, ignored -> 0);
        meters.recordCompaction("crew", "pipeline", false, false, 1, took);
        meters.recordCompaction("owner", "pipeline", true, true, 0, took);
        meters.recordCompactionStep("owner", "tool-output-pruning", 1);

        String scrape = given().when().get("/q/metrics").then().statusCode(200).extract().asString();
        return scrape.lines()
                .filter(line -> !line.startsWith("#") && !line.isBlank())
                .map(line -> line.split("[{ ]", 2)[0])
                .collect(Collectors.toSet());
    }

    /** The meter names {@link AgentMeters} writes down, read from its constants so none is forgotten. */
    private static Set<String> qlawkusMeterNames() {
        return Arrays.stream(AgentMeters.class.getFields())
                .filter(field -> Modifier.isStatic(field.getModifiers()) && field.getType() == String.class)
                .map(DashboardMetricsTest::valueOf)
                .filter(name -> name.startsWith("qlawkus."))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static String valueOf(Field field) {
        try {
            return (String) field.get(null);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }
}
