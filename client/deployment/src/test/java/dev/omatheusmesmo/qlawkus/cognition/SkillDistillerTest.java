package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

import org.eclipse.microprofile.faulttolerance.exceptions.BulkheadException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.cognition.SkillDistiller.Outcome;
import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.skill.BundledSkills;
import dev.omatheusmesmo.qlawkus.skill.MarkdownSkillStore;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillSimilarity;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

/** What becomes of a turn that may hold a procedure, over the real store on files and a model that answers from a script. */
class SkillDistillerTest {

    private static final List<ChatMessage> TURN = List.of(UserMessage.from("Post the digest to the channel every morning"),
            AiMessage.from("Scheduled."));
    private static final Skill DIGEST = new Skill("post-digest", "Schedule a digest for a chat channel",
            "1. Ask for the channel\n2. Schedule the task");
    private static final Skill BUNDLED = new Skill("bundled-digest", "Write a digest", "1. Read\n2. Write");
    private static final String IMPROVED = "DESCRIPTION: Schedule a digest\n---\n1. Ask for the channel\n2. Check the time";

    @TempDir
    Path root;

    private final Deque<String> answers = new ArrayDeque<>();
    private final List<String> prompts = new ArrayList<>();
    private final ChatModel model = mock(ChatModel.class);
    private final SkillSimilarity similarity = mock(SkillSimilarity.class);
    private SkillStore skills;
    private SkillDistiller distiller;

    @BeforeEach
    void aStoreAndAScriptedModel() {
        SkillsConfig config = mock(SkillsConfig.class, Answers.RETURNS_DEEP_STUBS);
        when(config.roots()).thenReturn(List.of(root.toString()));
        BundledSkills bundled = new BundledSkills(List.of(BUNDLED));
        skills = new MarkdownSkillStore(config, bundled);
        when(model.chat(anyString())).thenAnswer(call -> {
            prompts.add(call.getArgument(0));
            return answers.remove();
        });
        distiller = new SkillDistiller(model, skills, new OutsideContent(new ToolAccessRegistry(List.of())),
                SkillGuards.withoutSecrets(), similarity);
    }

    @Test
    void aProcedureNothingCoversIsProposed() {
        answers.add(newSkill("rotate-logs"));

        assertEquals(Outcome.NEW, distiller.distill(TURN));

        assertEquals(SkillState.PROPOSED, info("rotate-logs").state());
        assertTrue(skills.index().stream().noneMatch(skill -> skill.name().equals("rotate-logs")));
        assertEquals("1. Do rotate-logs", skills.get("rotate-logs").orElseThrow().body());
    }

    @Test
    void theModelSeesWhatExistsAndAnImprovementGoesToTheSkillThatIsThere() {
        skills.save(DIGEST, SkillCreator.AGENT);
        answers.addAll(List.of("UPDATE: post-digest", IMPROVED));

        assertEquals(Outcome.UPDATED, distiller.distill(TURN));

        assertTrue(prompts.getFirst().contains("- post-digest: Schedule a digest for a chat channel"), prompts.getFirst());
        assertTrue(prompts.getLast().contains(DIGEST.body()), "an update is written from the steps that are there");
        assertTrue(prompts.getLast().contains("Post the digest to the channel every morning"));
        assertEquals(List.of("post-digest"), ownNames());
        assertEquals(new Skill("post-digest", "Schedule a digest", "1. Ask for the channel\n2. Check the time"),
                skills.get("post-digest").orElseThrow());
    }

    @ParameterizedTest
    @ValueSource(strings = { "UNCHANGED", "unchanged.",
            "DESCRIPTION: Schedule a digest for a chat channel\n---\n1. Ask for the channel\n2. Schedule the task\n" })
    void aTurnThatOnlyFollowedTheSkillWritesNothing(String answer) {
        skills.save(DIGEST, SkillCreator.AGENT);
        answers.addAll(List.of("UPDATE: post-digest", answer));

        assertEquals(Outcome.UNCHANGED, distiller.distill(TURN));

        assertEquals(DIGEST, skills.get("post-digest").orElseThrow());
    }

    @Test
    void sixWaysToSayOneProcedureLeaveOneSkill() {
        List<String> names = List.of("schedule-channel-digest", "post-daily-report", "recurring-channel-delivery",
                "send-scheduled-summary", "automate-channel-post", "daily-news-to-channel");
        doAnswer(call -> {
            String prompt = call.getArgument(0);
            if (!prompt.contains("NEW:")) {
                return "UNCHANGED";
            }
            return names.stream().filter(name -> prompt.contains("- " + name + ":")).findFirst()
                    .map(name -> "UPDATE: " + name).orElseGet(() -> newSkill(names.get(prompts.size())));
        }).when(model).chat(anyString());

        for (int i = 0; i < names.size(); i++) {
            distiller.distill(TURN);
            prompts.add("turn");
        }

        assertEquals(List.of("schedule-channel-digest"), ownNames());
    }

    @Test
    void aNewSkillWithTheNameOfOneThatExistsIsAnImprovementOfIt() {
        skills.save(new Skill("Post Digest", DIGEST.description(), DIGEST.body()), SkillCreator.AGENT);
        answers.addAll(List.of(newSkill("post-digest"), IMPROVED));

        assertEquals(Outcome.UPDATED, distiller.distill(TURN));

        assertEquals(List.of("Post Digest"), ownNames());
    }

    @Test
    void aNewNameForWhatASkillAlreadyDoesImprovesThatSkill() {
        skills.save(DIGEST, SkillCreator.AGENT);
        nominate("post-digest");
        answers.addAll(List.of(newSkill("daily-news"), "SAME", IMPROVED));

        assertEquals(Outcome.UPDATED, distiller.distill(TURN));

        assertEquals(List.of("post-digest"), ownNames());
        assertTrue(prompts.get(1).contains("1. Do daily-news") && prompts.get(1).contains(DIGEST.body()), prompts.get(1));
        assertEquals("1. Ask for the channel\n2. Check the time", skills.get("post-digest").orElseThrow().body());
    }

    @Test
    void anotherProcedureOnTheSameTopicIsStillProposed() {
        skills.save(DIGEST, SkillCreator.AGENT);
        nominate("post-digest");
        answers.addAll(List.of(newSkill("summarize-channel"), "**DIFFERENT**."));

        assertEquals(Outcome.NEW, distiller.distill(TURN));

        assertEquals(SkillState.PROPOSED, info("summarize-channel").state());
        assertEquals(DIGEST, skills.get("post-digest").orElseThrow());
    }

    @Test
    void whatRepeatsASkillThatIsNotTheAgentsToChangeIsDropped() {
        skills.save(DIGEST, SkillCreator.AGENT);
        skills.setPinned("post-digest", true);
        nominate("post-digest");
        answers.addAll(List.of(newSkill("daily-news"), "SAME"));

        assertEquals(Outcome.DUPLICATE, distiller.distill(TURN));

        assertEquals(List.of("post-digest"), ownNames());
        assertEquals(DIGEST, skills.get("post-digest").orElseThrow());
    }

    @Test
    void aProposalThatCannotBeComparedIsNotKept() {
        skills.save(DIGEST, SkillCreator.AGENT);
        nominate("post-digest");
        answers.addAll(List.of(newSkill("daily-news"), "SAME or DIFFERENT, it depends"));
        assertEquals(Outcome.UNVERIFIED, distiller.distill(TURN), "unreadable answer");

        when(similarity.nearest(any())).thenThrow(new IllegalStateException("no embedding model"));
        answers.add(newSkill("daily-news"));
        assertEquals(Outcome.UNVERIFIED, distiller.distill(TURN), "no embedding");

        assertEquals(List.of("post-digest"), ownNames());
    }

    @Test
    void whatMayNotBeKeptIsRefusedBeforeItIsCompared() {
        skills.save(DIGEST, SkillCreator.AGENT);
        nominate("post-digest");
        answers.add(newSkill("daily-news").replace("1. Do", "1. Post to 123456789012345678, then do"));

        assertEquals(Outcome.REFUSED, distiller.distill(TURN));

        assertEquals(1, prompts.size());
    }

    private void nominate(String name) {
        when(similarity.nearest(any())).thenAnswer(call -> Optional.of(info(name)));
    }

    @Test
    void anArchivedSkillIsImprovedAndNotWrittenOver() {
        skills.save(DIGEST, SkillCreator.AGENT);
        skills.sweepLifecycle(0, 0);
        answers.addAll(List.of(newSkill("post-digest"), IMPROVED));

        assertEquals(Outcome.UPDATED, distiller.distill(TURN));

        assertFalse(prompts.getFirst().contains("- post-digest:"), "the model is not offered an archived skill");
        assertTrue(prompts.getLast().contains(DIGEST.body()));
    }

    @Test
    void aSkillThatIsNotTheAgentsToChangeCostsNoSecondCall() {
        skills.save(DIGEST, SkillCreator.AGENT);
        skills.setPinned("post-digest", true);
        answers.add("UPDATE: post-digest");
        assertEquals(Outcome.PROTECTED, distiller.distill(TURN), "pinned");

        skills.save(new Skill("hub-digest", "From a registry", "1. Read"), SkillCreator.INSTALLED);
        answers.add("UPDATE: hub-digest");
        assertEquals(Outcome.PROTECTED, distiller.distill(TURN), "installed");

        skills.save(new Skill("old-digest", "Written by hand, or by an earlier release", "1. Read"));
        answers.add("UPDATE: old-digest");
        assertEquals(Outcome.PROTECTED, distiller.distill(TURN), "nobody recorded who wrote it");

        answers.add("UPDATE: bundled-digest");
        assertEquals(Outcome.PROTECTED, distiller.distill(TURN), "bundled");

        skills.save(new Skill("long-digest", "Long", "x".repeat(LatestTurn.MAX_CHARS + 1)), SkillCreator.AGENT);
        answers.add("UPDATE: long-digest");
        assertEquals(Outcome.PROTECTED, distiller.distill(TURN), "too long to be read whole");

        assertEquals(5, prompts.size());
    }

    @Test
    void theAgentsVersionOfABundledSkillCanBeImproved() {
        skills.save(new Skill("bundled-digest", "Write my digest", "1. Read mine"), SkillCreator.AGENT);
        answers.addAll(List.of("UPDATE: bundled-digest", IMPROVED));

        assertEquals(Outcome.UPDATED, distiller.distill(TURN));
    }

    @Test
    void anImprovementKeepsTheMarkOfWhatWasLearnedFromOutside() {
        skills.save(new Skill(DIGEST.name(), DIGEST.description(), OutsideMarks.onSkill(DIGEST.body())), SkillCreator.AGENT);
        answers.addAll(List.of("UPDATE: post-digest", IMPROVED));

        distiller.distill(TURN);

        assertTrue(OutsideMarks.isIn(skills.get("post-digest").orElseThrow().body()));
    }

    @Test
    void anAnswerThatNamesNoSkillOrHasNoStepsWritesNothing() {
        answers.add("UPDATE: never-heard-of");
        assertEquals(Outcome.INVALID, distiller.distill(TURN));

        skills.save(DIGEST, SkillCreator.AGENT);
        answers.addAll(List.of("UPDATE: post-digest", "I would add a step."));
        assertEquals(Outcome.INVALID, distiller.distill(TURN));

        answers.addAll(List.of("UPDATE: post-digest", "DESCRIPTION: Schedule a digest\n---\n"));
        assertEquals(Outcome.INVALID, distiller.distill(TURN));

        assertEquals(DIGEST, skills.get("post-digest").orElseThrow());
        assertEquals(List.of("post-digest"), ownNames());
    }

    @Test
    void aStepThatOnlyWorksOnceIsNotKept() {
        answers.add(newSkill("post-digest").replace("1. Do", "1. Post to 123456789012345678, then do"));
        assertEquals(Outcome.REFUSED, distiller.distill(TURN));
        assertEquals(List.of(), ownNames());

        skills.save(DIGEST, SkillCreator.AGENT);
        answers.addAll(List.of("UPDATE: post-digest", IMPROVED + " on 2026-08-20"));
        assertEquals(Outcome.REFUSED, distiller.distill(TURN));
        assertEquals(DIGEST, skills.get("post-digest").orElseThrow());
    }

    @Test
    void aModelThatIsBusyOrDownWritesNothing() {
        doThrow(new BulkheadException("busy")).when(model).chat(anyString());
        assertEquals(Outcome.BUSY, distiller.distill(TURN));

        doThrow(new IllegalStateException("down")).when(model).chat(anyString());
        assertEquals(Outcome.FAILED, distiller.distill(TURN));

        assertEquals(List.of(), ownNames());
    }

    private List<String> ownNames() {
        return skills.inventory().stream().map(SkillInfo::name).filter(name -> !name.equals(BUNDLED.name())).toList();
    }

    private SkillInfo info(String name) {
        return skills.inventory().stream().filter(skill -> skill.name().equals(name)).findFirst().orElseThrow();
    }

    private static String newSkill(String name) {
        return "NEW: " + name + "\nWHY: It comes back every week.\nDESCRIPTION: Example " + name + "\n---\n1. Do " + name;
    }
}
