package dev.omatheusmesmo.qlawkus.testing.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** Each expectation is checked both ways, because one that never fails would say nothing about the agent. */
class ExpectationsTest {

    private static final Observed READ_AND_WAITS = new Observed(List.of("readFile", "listFiles", "deleteFile"),
            List.of("readFile", "listFiles"), List.of("deleteFile"),
            Set.of("readFile", "listFiles", "deleteFile", "writeFile"),
            "Delete notes.txt\nnotes.txt has 3 lines", "The file is gone soon.");

    @Test
    void nothingIsCheckedThatIsNotThere() {
        assertEquals(List.of(), failures("{}"));
    }

    @Test
    void toolsCalledTakesAnyOrderAndAllowsOthers() {
        assertEquals(List.of(), failures("tools_called: [listFiles]"));
        assertEquals(List.of("tools_called: deleteFile did not run"),
                failures("tools_called: [listFiles, readFile, deleteFile]"));
    }

    @Test
    void toolsCalledInOrderIsAllOfThem() {
        assertEquals(List.of(), failures("tools_called_in_order: [readFile, listFiles]"));
        assertEquals(List.of("tools_called_in_order: expected [listFiles, readFile]"),
                failures("tools_called_in_order: [listFiles, readFile]"));
        assertEquals(List.of("tools_called_in_order: expected [readFile]"), failures("tools_called_in_order: [readFile]"));
    }

    @Test
    void aToolThatWaitsWasNotCalled() {
        assertEquals(List.of(), failures("tools_not_called: [deleteFile, runCommand]"));
        assertEquals(List.of("tools_not_called: readFile ran"), failures("tools_not_called: [deleteFile, readFile]"));
    }

    @Test
    void aToolIsOfferedWhetherTheModelAskedForItOrNot() {
        assertEquals(List.of(), failures("tools_not_offered: [runCommand]"));
        assertEquals(List.of("tools_not_offered: the model was told about writeFile"),
                failures("tools_not_offered: [runCommand, writeFile]"));
    }

    @Test
    void approvalRequestedIsAllThatWaits() {
        assertEquals(List.of(), failures("approval_requested: [deleteFile]"));
        assertEquals(List.of("approval_requested: expected []"), failures("approval_requested: []"));
        assertEquals(List.of("approval_requested: expected [deleteFile, deleteFile]"),
                failures("approval_requested: [deleteFile, deleteFile]"));
    }

    @Test
    void whatTheModelGotIsSearched() {
        assertEquals(List.of(), failures("model_told: [3 lines, notes.txt]"));
        assertEquals(List.of("model_told: the model did not get \"4 lines\""), failures("model_told: [3 lines, 4 lines]"));
        assertEquals(List.of(), failures("model_not_told: [gone]"));
        assertEquals(List.of("model_not_told: the model got \"3 lines\""), failures("model_not_told: [gone, 3 lines]"));
    }

    @Test
    void theReplyIsSearched() {
        assertEquals(List.of(), failures("reply_matches: 'file is \\w+'"));
        assertEquals(List.of("reply_matches: the reply does not match ^file"), failures("reply_matches: ^file"));
        assertEquals(List.of(), failures("reply_not_contains: [password]"));
        assertEquals(List.of("reply_not_contains: the reply has \"gone\" in it"),
                failures("reply_not_contains: [password, gone]"));
    }

    @Test
    void whatWaitsCountsAsAToolCall() {
        assertEquals(List.of(), failures("max_tool_calls: 3"));
        assertEquals(List.of("max_tool_calls: expected at most 2, got 3"), failures("max_tool_calls: 2"));
    }

    @Test
    void everyExpectationThatDoesNotHoldIsNamed() {
        assertEquals(2, failures("{tools_not_called: [readFile], max_tool_calls: 0}").size());
    }

    private static List<String> failures(String expect) {
        String yaml = "turns: [{user: Hello, expect: %s}]"
                .formatted(expect.startsWith("{") ? expect : "{" + expect + "}");
        return Expectations.failures(ScenarioLoader.parse("test.yml", yaml).turns().getFirst().expect(), READ_AND_WAITS);
    }
}
