package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Answers;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.agent.ProgramMessage;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnGates;
import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class SkillExtractorInputTest {

    private static final ToolAccessRegistry TOOLS = new ToolAccessRegistry(List.of(
            tool("runCommand", AccessClass.EXECUTE, "tool.shell.ShellTool"),
            tool("readFile", AccessClass.READ, "tool.shell.FileTool"),
            tool("writeFile", AccessClass.UPDATE, "tool.shell.FileTool"),
            tool("editFile", AccessClass.UPDATE, "tool.shell.FileTool"),
            tool("globFiles", AccessClass.READ, "tool.shell.FileTool"),
            tool("scheduleTask", AccessClass.CREATE, "task.TaskSchedulerTool"),
            tool("readSheet", AccessClass.READ, "tools.google.sheets.SheetsTool"),
            tool("viewSkill", AccessClass.READ, "cognition.ViewSkillTool"),
            tool("searchMemories", AccessClass.READ, "cognition.SearchMemoriesTool"),
            tool("sendEmail", AccessClass.SEND, "tools.google.gmail.GmailTool")));

    @TempDir
    Path root;

    private final SkillStore skills = mock(SkillStore.class);
    private final List<SkillInfo> learned = new ArrayList<>();
    private final List<String> prompts = new ArrayList<>();
    private final List<List<ChatMessage>> asked = new ArrayList<>();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final InstantSource source = () -> this.now;
    private Instant now = Instant.parse("2026-08-20T12:00:00Z");
    private String answer = "NONE";
    private SkillExtractorObserver observer;

    @BeforeEach
    void aModelThatFindsNothing() {
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.chat(anyString())).thenAnswer(call -> {
            prompts.add(call.getArgument(0));
            return answer;
        });
        when(skills.inventory()).thenAnswer(call -> List.copyOf(learned));
        when(skills.learn(any())).thenAnswer(call -> {
            learned.add(new SkillInfo("learned-" + learned.size(), "Example", SkillState.PROPOSED, SkillCreator.LEARNED, now,
                    now, 0, false));
            return call.getArgument(0);
        });
        SkillsConfig config = mock(SkillsConfig.class, Answers.RETURNS_DEEP_STUBS);
        when(config.extractor().enabled()).thenReturn(true);
        TurnGates turnGates = mock(TurnGates.class);
        when(turnGates.worthIt(any(), any())).thenAnswer(call -> {
            asked.add(call.getArgument(1));
            return true;
        });
        observer = new SkillExtractorObserver(config, turnGates, TOOLS,
                new SkillLimit(skills, 100, root.resolve("told"), mock(OwnerChatDirectory.class), notice -> {
                }), new ExtractionBudget(skills, mock(SkillMerges.class), 3, source.withZone(ZoneOffset.UTC)),
                new SkillDistiller(chatModel, skills, new OutsideContent(TOOLS),
                        SkillGuards.withoutSecrets(), SkillGuards.withoutSimilarity()),
                new AgentMeters(registry));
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

    @ParameterizedTest(name = "{0}, answered in {1} characters: {2}")
    @CsvSource(delimiter = '|', value = {
            "writeFile readFile                               | 100 | false",
            "writeFile runCommand                             | 100 | false",
            "globFiles readFile editFile                      | 250 | false",
            "scheduleTask                                     | 250 | false",
            "writeFile runCommand runCommand                  | 100 | true",
            "readSheet sendEmail                              | 100 | true",
            "remoteTool remoteTool                            | 100 | true",
            "readFile readFile readFile writeFile editFile    | 100 | true",
            "runCommand                                       | 250 | true" })
    void whatTheStepsWereDecidesWhetherATurnIsRead(String tools, int answer, boolean read) {
        List<ChatMessage> turn = new ArrayList<>();
        turn.add(UserMessage.from("do it"));
        Stream.of(tools.split(" ")).forEach(tool -> turn.addAll(round(tool, "step", "ok")));
        turn.add(AiMessage.from("x".repeat(answer)));

        observer.onChatCompleted(new ChatCompletedEvent(turn));

        assertEquals(read ? 1 : 0, prompts.size());
    }

    @Test
    void aProcedureTheOwnerExplainsIsReadWhateverTheStepsWere() {
        List<ChatMessage> turn = new ArrayList<>();
        turn.add(UserMessage.from("write it down like this: first the title, then the date. ".repeat(4)));
        turn.addAll(round("writeFile", "notes.txt", "ok"));
        turn.add(AiMessage.from("Done."));

        observer.onChatCompleted(new ChatCompletedEvent(turn));

        assertEquals(1, prompts.size());
    }

    @ParameterizedTest
    @EnumSource(ProgramMessage.class)
    void aTurnAProgramStartedIsNotRead(ProgramMessage program) {
        List<ChatMessage> turn = new ArrayList<>(deployTurn("ok"));
        turn.set(0, UserMessage.from(program.opening() + "deploy the site"));

        observer.onChatCompleted(new ChatCompletedEvent(turn));

        assertEquals(List.of(), prompts);
        assertEquals(List.of(), asked);
    }

    @Test
    void lookingThingsUpInMemoryIsNotAStep() {
        List<ChatMessage> turn = new ArrayList<>();
        turn.add(UserMessage.from("what do I like?"));
        turn.addAll(round("viewSkill", "step", "ok"));
        turn.addAll(round("searchMemories", "step", "ok"));
        turn.add(AiMessage.from("Coffee."));

        observer.onChatCompleted(new ChatCompletedEvent(turn));

        assertEquals(List.of(), prompts);
    }

    @Test
    void pastTheDailyLimitNothingIsAskedUntilTheNextDay() {
        answer = "NEW: deploy\nWHY: every week\nDESCRIPTION: Deploy the site\n---\n1. make deploy";
        for (int i = 0; i < 3; i++) {
            observer.onChatCompleted(new ChatCompletedEvent(deployTurn("ok")));
        }
        assertEquals(3, prompts.size());
        assertEquals(3, outcomes("new"));

        observer.onChatCompleted(new ChatCompletedEvent(deployTurn("ok")));
        assertEquals(3, prompts.size());
        assertEquals(3, asked.size(), "the gate can be a model as well");
        assertEquals(1, outcomes("capped"));

        now = Instant.parse("2026-08-21T00:00:00Z");
        observer.onChatCompleted(new ChatCompletedEvent(deployTurn("ok")));
        assertEquals(4, prompts.size());
    }

    @Test
    void onlyANewSkillCountsForTheDailyLimit() {
        for (int i = 0; i < 5; i++) {
            observer.onChatCompleted(new ChatCompletedEvent(deployTurn("ok")));
        }

        assertEquals(5, prompts.size());
        assertEquals(5, outcomes("none"));
    }

    @Test
    void withAsManySkillsAsAllowedNothingIsAsked() {
        for (int i = 0; i < 100; i++) {
            learned.add(new SkillInfo("skill-" + i, "Example", SkillState.ARCHIVED, SkillCreator.UNKNOWN, null, now, 0,
                    false));
        }

        observer.onChatCompleted(new ChatCompletedEvent(deployTurn("ok")));

        assertEquals(List.of(), prompts);
        assertEquals(List.of(), asked);
        assertEquals(1, outcomes("full"));
    }

    private int outcomes(String outcome) {
        return (int) registry.get(AgentMeters.SKILL_EXTRACTOR).tag("outcome", outcome).counter().count();
    }

    private static List<ChatMessage> deployTurn(String result) {
        List<ChatMessage> turn = new ArrayList<>();
        turn.add(UserMessage.from("deploy the site"));
        turn.addAll(round("make build", "built"));
        turn.addAll(round("make deploy", result));
        turn.add(AiMessage.from("Deployed."));
        return turn;
    }

    private static ToolAccessEntry tool(String name, AccessClass access, String bean) {
        return new ToolAccessEntry(name, access, AccessSource.DECLARED, "dev.omatheusmesmo.qlawkus." + bean + "#" + name);
    }

    private static List<ChatMessage> round(String command, String result) {
        return round("runCommand", command, result);
    }

    private static List<ChatMessage> round(String tool, String command, String result) {
        ToolExecutionRequest call = ToolExecutionRequest.builder().id(command).name(tool)
                .arguments("{\"command\":\"" + command + "\"}").build();
        return List.of(AiMessage.from(call), ToolExecutionResultMessage.from(call, result));
    }
}
