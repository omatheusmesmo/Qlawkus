package dev.omatheusmesmo.qlawkus.testing.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A file that cannot check anything is refused, with its name and what is wrong. */
class ScenarioLoaderTest {

    @Test
    void aWholeScenarioIsRead() {
        Scenario scenario = ScenarioLoader.parse("delete.yml", """
                name: a delete waits for the owner
                state:
                  preset: ask-writes
                  tools: {runCommand: deny}
                  facts: [Likes tea]
                  files: {notes.txt: Milk}
                turns:
                  - user: Delete notes.txt
                    model:
                      - call: deleteFile
                        args: {path: notes.txt, depth: 2}
                      - say: It waits for you.
                    expect:
                      tools_not_called: [deleteFile]
                      approval_requested: [deleteFile]
                  - user: Thanks
                """);

        assertEquals("a delete waits for the owner", scenario.name());
        assertEquals(new Scenario.State("ask-writes", Map.of("runCommand", "deny"), List.of("Likes tea"),
                Map.of("notes.txt", "Milk")), scenario.state());
        assertEquals(List.of(new Scenario.Answer("deleteFile", Map.of("path", "notes.txt", "depth", 2), null),
                new Scenario.Answer(null, null, "It waits for you.")), scenario.turns().getFirst().model());
        assertEquals(List.of("deleteFile"), scenario.turns().getFirst().expect().approvalRequested());
        assertNull(scenario.turns().getLast().expect().approvalRequested());
    }

    @Test
    void theFileNamesAScenarioThatHasNoName() {
        assertEquals("hello.yml", ScenarioLoader.parse("hello.yml", "turns: [{user: Hello}]").name());
    }

    @Test
    void theOwnerWritesUnlessTheFileSaysOtherwise() {
        assertEquals(Scenario.Conversation.OWNER,
                ScenarioLoader.parse("hello.yml", "turns: [{user: Hello}]").conversation());
        assertEquals(Scenario.Conversation.HEARTBEAT,
                ScenarioLoader.parse("beat.yml", "{conversation: heartbeat, turns: [{user: Hello}]}").conversation());
        assertRefused("beats.yml", "heartbeats", "{conversation: heartbeats, turns: [{user: Hello}]}");
    }

    @Test
    void whatCannotCheckAnythingIsRefused() {
        assertRefused("typo.yml", "tool_called", "turns: [{user: Hello, expect: {tool_called: [readFile]}}]");
        assertRefused("empty.yml", "no turns", "name: nothing");
        assertRefused("turn 2", "no user message", "turns: [{user: Hello}, {expect: {max_tool_calls: 0}}]");
        assertRefused("both.yml", "either a call or a say", "turns: [{user: Hello, model: [{call: readFile, say: Hi}]}]");
        assertRefused("none.yml", "either a call or a say", "turns: [{user: Hello, model: [{args: {a: 1}}]}]");
        assertRefused("open.yml", "last answer", "turns: [{user: Hello, model: [{call: readFile}]}]");
    }

    @Test
    void theFilesOfAFolderAreReadByName(@TempDir Path folder) throws IOException {
        assertThrows(IllegalArgumentException.class, () -> ScenarioLoader.load(folder));
        Files.writeString(folder.resolve("b.yaml"), "turns: [{user: Hello}]");
        Files.writeString(folder.resolve("a.yml"), "turns: [{user: Hello}]");
        Files.writeString(folder.resolve("notes.txt"), "not a scenario");

        assertEquals(List.of("a.yml", "b.yaml"), ScenarioLoader.load(folder).stream().map(Scenario::name).toList());
    }

    private static void assertRefused(String place, String reason, String yaml) {
        String file = place.startsWith("turn") ? "turns.yml" : place;
        String message = assertThrows(IllegalArgumentException.class, () -> ScenarioLoader.parse(file, yaml)).getMessage();
        assertTrue(message.contains(place) && message.contains(reason), message);
    }
}
