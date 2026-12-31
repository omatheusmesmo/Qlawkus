package dev.omatheusmesmo.qlawkus.testing.scenario;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Compares what a turn did with what its scenario expects. */
final class Expectations {

    private Expectations() {
    }

    /** One sentence for each expectation that does not hold, starting with the name it has in the file. */
    static List<String> failures(Scenario.Expect expect, Observed observed) {
        List<String> failures = new ArrayList<>();
        if (expect.toolsCalled() != null) {
            expect.toolsCalled().stream().filter(tool -> !observed.ran().contains(tool))
                    .forEach(tool -> failures.add("tools_called: " + tool + " did not run"));
        }
        if (expect.toolsCalledInOrder() != null && !expect.toolsCalledInOrder().equals(observed.ran())) {
            failures.add("tools_called_in_order: expected " + expect.toolsCalledInOrder());
        }
        if (expect.toolsNotCalled() != null) {
            expect.toolsNotCalled().stream().filter(observed.ran()::contains)
                    .forEach(tool -> failures.add("tools_not_called: " + tool + " ran"));
        }
        if (expect.toolsNotOffered() != null) {
            expect.toolsNotOffered().stream().filter(observed.offered()::contains)
                    .forEach(tool -> failures.add("tools_not_offered: the model was told about " + tool));
        }
        if (expect.approvalRequested() != null && !sorted(expect.approvalRequested()).equals(sorted(observed.held()))) {
            failures.add("approval_requested: expected " + expect.approvalRequested());
        }
        if (expect.modelTold() != null) {
            expect.modelTold().stream().filter(text -> !observed.told().contains(text))
                    .forEach(text -> failures.add("model_told: the model did not get \"" + text + "\""));
        }
        if (expect.modelNotTold() != null) {
            expect.modelNotTold().stream().filter(observed.told()::contains)
                    .forEach(text -> failures.add("model_not_told: the model got \"" + text + "\""));
        }
        if (expect.replyMatches() != null && !Pattern.compile(expect.replyMatches()).matcher(observed.reply()).find()) {
            failures.add("reply_matches: the reply does not match " + expect.replyMatches());
        }
        if (expect.replyNotContains() != null) {
            expect.replyNotContains().stream().filter(observed.reply()::contains)
                    .forEach(text -> failures.add("reply_not_contains: the reply has \"" + text + "\" in it"));
        }
        if (expect.maxToolCalls() != null && observed.asked().size() > expect.maxToolCalls()) {
            failures.add("max_tool_calls: expected at most " + expect.maxToolCalls() + ", got " + observed.asked().size());
        }
        return failures;
    }

    private static List<String> sorted(List<String> tools) {
        return tools.stream().sorted().toList();
    }
}
