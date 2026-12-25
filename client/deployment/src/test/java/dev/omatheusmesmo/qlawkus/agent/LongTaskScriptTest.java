package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.regex.Pattern;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.testing.LongTurnFixture;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/**
 * The long task has to be the same task every time, or a row of the table that changes between two strategies
 * could be the script moving and not the strategy: same rounds, same compactions, same requests for the same code.
 * The system message is left out, and the run id and the current time in the other messages are masked.
 */
@QuarkusTest
@TestProfile(LongTurnCompactionFixtureTest.Profiles.class)
@ConnectWireMock
class LongTaskScriptTest {

    private static final Pattern RUN_TOKEN = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Pattern CURRENT_TIME = Pattern.compile("Right now it is \\*\\*[^*]+\\*\\*");

    WireMock wiremock;

    @Inject
    AgentRunner runner;

    @Inject
    LongTurnCompactionFixtureTest.Compactions compactions;

    @Inject
    @QlawTool
    LongTaskTools tools;

    @Test
    void theSameCodeReplaysTheSameRoundsCompactionsAndRequests() {
        LongTaskScenario scenario = new LongTaskScenario(wiremock, runner, compactions, tools);

        LongTaskScenario.Outcome first = scenario.play(LongTaskScenario.Strategy.BASELINE);
        LongTaskScenario.Outcome second = scenario.play(LongTaskScenario.Strategy.BASELINE);

        List<LongTurnFixture.Round> script = LongTurnFixture.script(LongTurnFixture.FEW_FILES);
        assertEquals(LongTurnFixture.ROUNDS, script.size());
        assertEquals("runBuild", script.get(LongTurnFixture.RED_ROUND - 1).tool());
        assertEquals(first.compactions(), second.compactions());
        assertEquals(withoutSystemAndRun(first.lastCall()), withoutSystemAndRun(second.lastCall()));
    }

    private static List<String> withoutSystemAndRun(LongTaskScenario.Request request) {
        return request.messages().stream().filter(message -> !message.role().equals("system"))
                .map(message -> message.role() + ":" + masked(message.text())).toList();
    }

    private static String masked(String text) {
        return CURRENT_TIME.matcher(RUN_TOKEN.matcher(text).replaceAll("<run>")).replaceAll("<now>");
    }
}
