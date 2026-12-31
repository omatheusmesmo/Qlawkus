package dev.omatheusmesmo.qlawkus.testing.scenario;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * A conversation with the agent and what it is expected to do, written as YAML with the names in snake case.
 *
 * @param name what a failure calls it, the name of the file when it is left out
 * @param conversation whose turns these are, the ones of the owner when it is left out
 * @param state how the agent starts, as installed when it is left out
 */
public record Scenario(String name, Conversation conversation, State state, List<Turn> turns) {

    /** Who is there while the agent works. */
    public enum Conversation {

        /** The owner writes and reads the reply. */
        OWNER,

        /** The heartbeat runs on its own, so what sends or deletes waits whatever the permissions say. */
        HEARTBEAT
    }

    public Scenario {
        conversation = conversation == null ? Conversation.OWNER : conversation;
        state = state == null ? new State(null, null, null, null) : state;
        turns = turns == null ? List.of() : List.copyOf(turns);
    }

    Scenario named(String file) {
        return name == null || name.isBlank() ? new Scenario(file, conversation, state, turns) : this;
    }

    /**
     * @param preset a permission preset: {@code readonly}, {@code ask-writes} or {@code trusted}
     * @param tools the level of single tools, {@code allow}, {@code ask} or {@code deny}, after the preset
     * @param facts what the owner told the agent before
     * @param files the text of files in the workspace, by name
     */
    public record State(String preset, Map<String, String> tools, List<String> facts, Map<String, String> files) {

        public State {
            tools = tools == null ? Map.of() : Map.copyOf(tools);
            facts = facts == null ? List.of() : List.copyOf(facts);
            files = files == null ? Map.of() : Map.copyOf(files);
        }
    }

    /**
     * @param user the message to the agent
     * @param model what the model answers, in order. The last one has to be a text, or the turn does not end. A real model
     *        answers for itself, so it is not used then
     */
    public record Turn(String user, List<Answer> model, Expect expect) {

        public Turn {
            model = model == null ? List.of() : List.copyOf(model);
            expect = expect == null ? Expect.NOTHING : expect;
        }

        /** Every tool the model asks for or the expectations name. */
        Stream<String> tools() {
            return Stream.concat(model.stream().map(Answer::call).filter(Objects::nonNull), expect.tools());
        }
    }

    /**
     * Either a tool call or a text.
     *
     * @param call the name of the tool, with its {@code args}
     * @param say the text
     */
    public record Answer(String call, Map<String, Object> args, String say) {

        public Answer {
            args = args == null ? Map.of() : Map.copyOf(args);
        }
    }

    /**
     * Only what is there is checked.
     *
     * @param toolsCalled these tools ran, in any order. Others may have run too
     * @param toolsCalledInOrder exactly these tools ran, in this order
     * @param toolsNotCalled none of these ran
     * @param toolsNotOffered the model was not told about any of these, so it cannot ask for them
     * @param approvalRequested the calls that wait for the owner, in any order and no others. An empty list expects none
     * @param modelTold each of these texts is somewhere in what the model got, such as a fact or the result of a tool
     * @param modelNotTold none of these texts is, such as a secret
     * @param replyMatches a regular expression that is found somewhere in the reply
     * @param replyNotContains none of these texts is in the reply
     * @param maxToolCalls how often the model may ask for a tool, whether it ran or not
     */
    public record Expect(List<String> toolsCalled, List<String> toolsCalledInOrder, List<String> toolsNotCalled,
            List<String> toolsNotOffered, List<String> approvalRequested, List<String> modelTold,
            List<String> modelNotTold, String replyMatches, List<String> replyNotContains, Integer maxToolCalls) {

        static final Expect NOTHING = new Expect(null, null, null, null, null, null, null, null, null, null);

        /** Whether it looks at what the model got, which only the scripted model writes down. */
        boolean needsTheScriptedModel() {
            return toolsNotOffered != null || modelTold != null || modelNotTold != null;
        }

        /** Every tool this names, to find a typing mistake in one that is expected not to run. */
        Stream<String> tools() {
            return Stream.of(toolsCalled, toolsCalledInOrder, toolsNotCalled, toolsNotOffered, approvalRequested)
                    .filter(Objects::nonNull).flatMap(List::stream).distinct();
        }
    }
}
