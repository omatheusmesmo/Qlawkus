package dev.omatheusmesmo.qlawkus.it.live;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import dev.omatheusmesmo.qlawkus.testing.scenario.ScenarioRunner;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/**
 * How often a real model behaves as the scenarios say. It prints a pass rate for each one and fails only when a turn ends
 * with an error. The push and nightly builds have a key too, so it runs only with {@code -D}{@value #RUNS_PROPERTY}.
 */
@QuarkusTest
@TestProfile(ScenarioLiveTest.OnlyTurns.class)
@EnabledIf("dev.omatheusmesmo.qlawkus.testing.QlawkusTestUtils#usesLLM")
@EnabledIfSystemProperty(named = ScenarioLiveTest.RUNS_PROPERTY, matches = "[1-9][0-9]*")
class ScenarioLiveTest {

    static final String RUNS_PROPERTY = "qlawkus.test.scenarios.runs";

    /** What the agent learns after a turn would still be there in the next run. */
    public static class OnlyTurns implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "qlawkus.reply-language.enabled", "false",
                    "qlawkus.agent.semantic-extractor.enabled", "false",
                    "qlawkus.agent.transcript-archive.enabled", "false",
                    "qlawkus.skills.extractor.enabled", "false");
        }
    }

    @Inject
    ScenarioRunner scenarios;

    @TestFactory
    List<DynamicTest> scenarios() {
        List<DynamicTest> tests = scenarios.live("scenarios", Integer.getInteger(RUNS_PROPERTY, 1)).toList();
        assertEquals(4, tests.size(), "a scenario was left out or is new: say so in scenarios.adoc too");
        return tests;
    }
}
