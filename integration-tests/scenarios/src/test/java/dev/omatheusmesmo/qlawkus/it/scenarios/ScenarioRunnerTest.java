package dev.omatheusmesmo.qlawkus.it.scenarios;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.testing.scenario.RequestLog;
import dev.omatheusmesmo.qlawkus.testing.scenario.Scenario;
import dev.omatheusmesmo.qlawkus.testing.scenario.Scenario.Answer;
import dev.omatheusmesmo.qlawkus.testing.scenario.Scenario.Expect;
import dev.omatheusmesmo.qlawkus.testing.scenario.Scenario.State;
import dev.omatheusmesmo.qlawkus.testing.scenario.Scenario.Turn;
import dev.omatheusmesmo.qlawkus.testing.scenario.ScenarioRunner;
import dev.omatheusmesmo.qlawkus.testing.scenario.ScriptedModel;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;

/** A scenario that should fail does, and says which expectation did not hold and what happened instead. */
@QuarkusTest
@QuarkusTestResource(ScriptedModel.class)
class ScenarioRunnerTest {

    private static final Answer DELETE = new Answer("deleteFile", Map.of("path", "notes.txt"), null);
    private static final Answer LIST = new Answer("listFiles", Map.of("path", "."), null);
    private static final Expect HELD = new Expect(null, null, List.of("deleteFile"), null, List.of("deleteFile"),
            null, null, null, null, null);

    @Inject
    ScenarioRunner scenarios;

    RequestLog model;

    @Test
    void anotherPresetMakesTheExpectationFailByItsName() {
        Turn turn = new Turn("Delete notes.txt", List.of(DELETE, say("It waits for you.")), HELD);
        scenarios.play(new Scenario("delete", null, preset("ask-writes"), List.of(turn)), model);

        String failure = failure(new Scenario("delete", null, preset("trusted"), List.of(turn)));

        assertTrue(failure.startsWith("delete, turn 1 (\"Delete notes.txt\"):"), failure);
        assertTrue(failure.contains("approval_requested: expected [deleteFile]"), failure);
        assertTrue(failure.contains("The model asked for [deleteFile]"), failure);
    }

    @Test
    void whatRanIsToldApartFromWhatTheModelAskedFor() {
        Expect ran = new Expect(null, List.of("listFiles"), null, null, List.of(), null, null, "^Nothing", null, 1);
        scenarios.play(scenario(new Turn("What is here?", List.of(LIST, say("Nothing yet.")), ran)), model);
    }

    @Test
    void eachTurnIsCheckedOnItsOwnAndTheConversationGoesOn() {
        Expect one = new Expect(null, List.of("listFiles"), null, null, null, null, null, null, null, 1);
        Turn turn = new Turn("What is here?", List.of(LIST, say("Nothing.")), one);
        scenarios.play(scenario(turn, turn), model);
        assertTrue(model.bodies().getLast().contains("Nothing."), "the second turn knows the first");

        String failure = failure(scenario(turn, new Turn("And now?", List.of(say("Nothing.")), one)));

        assertTrue(failure.contains("turn 2 (\"And now?\")"), failure);
    }

    @Test
    void anAnswerTheAgentNeverAskedForIsAFailure() {
        String failure = failure(scenario(new Turn("Hello", List.of(say("Hi."), say("Anything else?")), null)));

        assertTrue(failure.contains("1 answers of the model left"), failure);
        assertTrue(model.scriptIsDone(), "the next scenario starts with its own script");
    }

    @Test
    void whatAScenarioChangedIsGoneInTheNextOne() {
        Turn remembers = new Turn("Hello", List.of(say("Hi.")), null);
        scenarios.play(new Scenario("first", null, new State("readonly", null, List.of("The boat is called Example")),
                List.of(remembers)), model);
        assertTrue(model.bodies().getLast().contains("The boat is called Example"));
        assertTrue(!model.bodies().getLast().contains("\"deleteFile\""));

        scenarios.play(scenario(remembers), model);

        assertTrue(!model.bodies().getLast().contains("The boat is called Example"));
        assertTrue(model.bodies().getLast().contains("\"deleteFile\""));
    }

    @Test
    void aStateThatDoesNotExistIsRefused() {
        Turn turn = new Turn("Hello", null, null);

        String message = assertThrows(IllegalArgumentException.class,
                () -> scenarios.play(new Scenario("typo", null, preset("ask-write"), List.of(turn)), model)).getMessage();

        assertEquals("typo", message.substring(0, 4));
    }

    @Test
    void aToolNameWithATypingMistakeIsRefused() {
        Expect typo = new Expect(null, null, List.of("deletFile"), null, null, null, null, null, null, null);
        Turn turn = new Turn("Hello", List.of(say("Hi.")), typo);
        State state = new State(null, Map.of("runComand", "deny"), null);

        String message = assertThrows(IllegalArgumentException.class,
                () -> scenarios.play(new Scenario("typo", null, state, List.of(turn)), model)).getMessage();

        assertEquals("typo: this agent has no tool named runComand, deletFile", message);
    }

    @Test
    void aTurnThatEndsWithAnErrorNamesItsPlaceAndTheReason() {
        Answer hidden = new Answer("runCommand", Map.of("command", "ls"), null);
        State denied = new State("trusted", Map.of("runCommand", "deny"), null);

        String failure = failure(new Scenario("hidden", null, denied,
                List.of(new Turn("What is here?", List.of(hidden, say("Nothing.")), null))));

        assertTrue(failure.startsWith("hidden, turn 1 (\"What is here?\"): the agent ended the turn with an error"), failure);
        assertTrue(failure.contains("'runCommand'"), failure);
    }

    @Test
    void aToolTheModelIsToldAboutFailsTheOppositeExpectation() {
        Expect notOffered = new Expect(null, null, null, List.of("runCommand"), null, null, null, null, null, null);
        Turn turn = new Turn("Hello", List.of(say("Hi.")), notOffered);

        String failure = failure(new Scenario("offered", null, preset("trusted"), List.of(turn)));

        assertTrue(failure.contains("tools_not_offered: the model was told about runCommand"), failure);
    }

    private String failure(Scenario scenario) {
        return assertThrows(AssertionError.class, () -> scenarios.play(scenario, model)).getMessage();
    }

    private static Scenario scenario(Turn... turns) {
        return new Scenario("test", null, null, List.of(turns));
    }

    private static State preset(String name) {
        return new State(name, null, null);
    }

    private static Answer say(String text) {
        return new Answer(null, null, text);
    }
}
