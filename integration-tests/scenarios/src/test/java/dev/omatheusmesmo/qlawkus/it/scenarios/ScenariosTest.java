package dev.omatheusmesmo.qlawkus.it.scenarios;

import java.util.stream.Stream;

import jakarta.inject.Inject;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import dev.omatheusmesmo.qlawkus.testing.scenario.RequestLog;
import dev.omatheusmesmo.qlawkus.testing.scenario.ScenarioRunner;
import dev.omatheusmesmo.qlawkus.testing.scenario.ScriptedModel;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
@QuarkusTestResource(ScriptedModel.class)
class ScenariosTest {

    @Inject
    ScenarioRunner scenarios;

    RequestLog model;

    @TestFactory
    Stream<DynamicTest> scenarios() {
        return scenarios.tests("scenarios", model);
    }
}
