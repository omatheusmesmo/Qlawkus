package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnGates;
import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;

class SkillExtractorInputTest {

    private final List<String> prompts = new ArrayList<>();
    private final List<List<ChatMessage>> asked = new ArrayList<>();
    private SkillExtractorObserver observer;

    @BeforeEach
    void aModelThatFindsNothing() {
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.chat(anyString())).thenAnswer(call -> {
            prompts.add(call.getArgument(0));
            return "NONE";
        });
        SkillsConfig config = mock(SkillsConfig.class, Answers.RETURNS_DEEP_STUBS);
        when(config.extractor().enabled()).thenReturn(true);
        TurnGates turnGates = mock(TurnGates.class);
        when(turnGates.worthIt(any(), any())).thenAnswer(call -> {
            asked.add(call.getArgument(1));
            return true;
        });
        observer = new SkillExtractorObserver(chatModel, mock(SkillStore.class), config, turnGates);
    }

    @Test
    void onlyTheTurnThatJustEndedIsRead() {
        List<ChatMessage> window = new ArrayList<>();
        window.add(SystemMessage.from("SYSTEM PROMPT"));
        for (int i = 0; i < 500; i++) {
            window.add(UserMessage.from("old question " + i));
            window.add(AiMessage.from("old answer " + i));
        }
        window.addAll(deployTurn("done"));

        observer.onChatCompleted(new ChatCompletedEvent(window));

        String prompt = prompts.getFirst();
        assertFalse(prompt.contains("old question"), "an earlier turn was read again");
        assertFalse(prompt.contains("SYSTEM PROMPT"));
        assertTrue(prompt.contains("deploy the site"));
        assertTrue(prompt.contains("runCommand"), "the steps of a procedure are the tools that ran");
        assertTrue(prompt.contains("make deploy"));
        assertTrue(prompt.contains("Deployed."));
        assertEquals(deployTurn("done"), asked.getFirst(), "the gate judges the same turn");
    }

    @Test
    void aLongTurnIsBounded() {
        List<ChatMessage> window = new ArrayList<>();
        window.add(UserMessage.from("deploy the site"));
        for (int i = 0; i < 100; i++) {
            window.addAll(round("step-" + i, "x".repeat(20_000)));
        }
        window.add(AiMessage.from("Deployed."));

        observer.onChatCompleted(new ChatCompletedEvent(window));

        String prompt = prompts.getFirst();
        assertTrue(prompt.length() < LatestTurn.MAX_CHARS + 2_000, "sent " + prompt.length() + " characters");
        assertTrue(prompt.contains("deploy the site"), "what the owner asked for is always kept");
        assertTrue(prompt.contains("Deployed."));
        assertTrue(prompt.contains("step-99"));
    }

    @Test
    void smallTalkCostsNoModelCall() {
        observer.onChatCompleted(new ChatCompletedEvent(List.of(
                UserMessage.from("good morning"), AiMessage.from("Good morning! What can I do for you today?"))));

        assertEquals(List.of(), prompts);
        assertEquals(List.of(), asked, "the gate can be a model as well");
    }

    @Test
    void aProcedureExplainedInWordsIsRead() {
        observer.onChatCompleted(new ChatCompletedEvent(List.of(UserMessage.from("how do we publish a release?"),
                AiMessage.from("""
                        1. Set the version in the project file and open a pull request.
                        2. Wait for the checks and merge it, which pushes the tag.
                        3. Read the draft release notes, add what changed for the owner, and publish them.
                        4. Close the milestone and update the roadmap."""))));

        assertEquals(1, prompts.size());
    }

    @Test
    void oneToolCallIsNotAProcedureHoweverMuchItReturned() {
        List<ChatMessage> turn = new ArrayList<>();
        turn.add(UserMessage.from("what is in notes.txt?"));
        turn.addAll(round("cat notes.txt", "x".repeat(5_000)));
        turn.add(AiMessage.from("A list of groceries."));

        observer.onChatCompleted(new ChatCompletedEvent(turn));

        assertEquals(List.of(), prompts);
        assertEquals(List.of(), asked);
    }

    @Test
    void aShortTurnWithTwoStepsIsRead() {
        observer.onChatCompleted(new ChatCompletedEvent(deployTurn("ok")));

        assertEquals(1, prompts.size());
    }

    @Test
    void aProcedureExplainedAfterOneToolCallIsRead() {
        List<ChatMessage> turn = new ArrayList<>();
        turn.add(UserMessage.from("read RELEASE.md and tell me how we publish"));
        turn.addAll(round("cat RELEASE.md", "ok"));
        turn.add(AiMessage.from("1. Set the version and open a pull request. ".repeat(6)));

        observer.onChatCompleted(new ChatCompletedEvent(turn));

        assertEquals(1, prompts.size());
    }

    private static List<ChatMessage> deployTurn(String result) {
        List<ChatMessage> turn = new ArrayList<>();
        turn.add(UserMessage.from("deploy the site"));
        turn.addAll(round("make build", "built"));
        turn.addAll(round("make deploy", result));
        turn.add(AiMessage.from("Deployed."));
        return turn;
    }

    private static List<ChatMessage> round(String command, String result) {
        ToolExecutionRequest call = ToolExecutionRequest.builder().id(command).name("runCommand")
                .arguments("{\"command\":\"" + command + "\"}").build();
        return List.of(AiMessage.from(call), ToolExecutionResultMessage.from(call, result));
    }
}
