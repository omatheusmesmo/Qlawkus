package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.eclipse.microprofile.faulttolerance.exceptions.BulkheadException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Answers;

import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.skill.BundledSkills;
import dev.omatheusmesmo.qlawkus.skill.MarkdownSkillStore;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillSimilarity;
import dev.omatheusmesmo.qlawkus.skill.SkillSimilarity.Pair;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import tools.jackson.databind.json.JsonMapper;

/** From skills that look alike to one the owner accepted, over the store on files. */
class SkillCurationJobTest {

    private static final String DIGEST = """
            SAME: %s
            NAME: Send Digest
            DESCRIPTION: Send a digest to a channel
            ---
            1. Collect the news
            2. Send them to <channel>""";

    @TempDir
    Path root;

    private final ChatModel model = mock(ChatModel.class);
    private final SkillSimilarity similarity = mock(SkillSimilarity.class);
    private final Deque<String> answers = new ArrayDeque<>();
    private final List<String> prompts = new ArrayList<>();
    private final InstantSource source = () -> this.now;
    private Instant now = Instant.now();
    private List<Pair> close = List.of();
    private SkillsConfig config;
    private SkillStore store;
    private SkillMerges merges;
    private SkillCurationJob job;
    private SkillAdminService admin;

    @BeforeEach
    void setUp() {
        config = mock(SkillsConfig.class, Answers.RETURNS_DEEP_STUBS);
        when(config.roots()).thenReturn(List.of(root.resolve("skills").toString()));
        when(config.proposals().promoteAfterUses()).thenReturn(2);
        when(config.curation().maxCalls()).thenReturn(5);
        store = new MarkdownSkillStore(config, new BundledSkills(List.of()));
        when(similarity.pairs(any())).thenAnswer(call -> {
            Predicate<SkillInfo> eligible = call.getArgument(0);
            List<String> names = store.inventory().stream().filter(eligible).map(SkillInfo::name).toList();
            return close.stream().filter(pair -> names.contains(pair.one()) && names.contains(pair.other())).toList();
        });
        when(model.chat(anyString())).thenAnswer(call -> {
            prompts.add(call.getArgument(0));
            return answers.remove();
        });
        restart();
    }

    /** Everything that is only in memory is gone. */
    private void restart() {
        merges = new SkillMerges(root.resolve("state").resolve(SkillMerges.FILE_NAME), source.withZone(ZoneOffset.UTC));
        job = new SkillCurationJob(mock(AgentMeters.class), store, similarity, merges,
                new SkillMerger(model, store, merges, SkillGuards.withoutSecrets()), config, mock(ActivityLog.class));
        admin = new SkillAdminService(store, merges);
    }

    @Test
    void sixWordingsOfOneProcedureBecomeOneProposalAndStayAsTheyAre() {
        String[] names = { "digest-1", "digest-2", "digest-3", "digest-4", "digest-5", "digest-6", "digest-7" };
        save(names);
        close = around("digest-1", names);
        List<Skill> before = bodies();
        answers.add(DIGEST.formatted("2, 3, 4, 5, 6"));

        assertEquals(1, job.curateNow());

        assertEquals(SkillState.PROPOSED, states().get("send-digest"));
        assertEquals("1. Collect the news\n2. Send them to <channel>", store.get("send-digest").orElseThrow().body());
        assertEquals(before, bodies().stream().filter(skill -> !skill.name().equals("send-digest")).toList());
        assertEquals(List.of(names), injected(), "nothing leaves the index before the owner accepts");
        assertEquals(List.of("digest-1", "digest-2", "digest-3", "digest-4", "digest-5", "digest-6"),
                merges.replacedBy("send-digest"));
        assertFalse(prompts.getFirst().contains("Skill 7: "), "one question holds six at most");
        assertTrue(prompts.getFirst().contains("Skill 1: digest-1 (About digest-1)\n1. Do digest-1"), prompts.getFirst());

        assertEquals(0, job.curateNow());
        assertEquals(1, prompts.size(), "what waits for the owner is not asked about again");
    }

    @Test
    void acceptingArchivesExactlyWhatWasMergedAlsoAfterARestart() {
        save("digest-1", "digest-2", "digest-3");
        close = around("digest-1", "digest-1", "digest-2", "digest-3");
        answers.add(DIGEST.formatted("3"));
        job.curateNow();
        restart();

        assertTrue(admin.accept("send-digest"));

        assertEquals(List.of("digest-2", "send-digest"), injected());
        assertEquals(SkillState.ARCHIVED, states().get("digest-1"));
        assertTrue(store.get("digest-3").isPresent(), "an archived skill can still be loaded");
        assertEquals("send-digest", merges.replacementOf("digest-3").orElseThrow());
        assertTrue(merges.replacementOf("digest-2").isEmpty());
        assertTrue(merges.replacedBy("send-digest").isEmpty());
    }

    @Test
    void aProposalTakenUpByItsUseArchivesTheOthersOnTheNextRun() {
        mergeTwo();
        store.recordUse("send-digest");
        job.curateNow();
        assertEquals(List.of("digest-1", "digest-2"), injected());

        store.recordUse("send-digest");
        job.curateNow();

        assertEquals(List.of("send-digest"), injected());
    }

    @Test
    void aSkillThatWasPinnedOrChangedSinceStays() {
        save("digest-1", "digest-2", "digest-3");
        close = around("digest-1", "digest-1", "digest-2", "digest-3");
        answers.add(DIGEST.formatted("2, 3"));
        job.curateNow();
        store.setPinned("digest-1", true);
        store.save(new Skill("digest-2", "About digest-2", "1. Another way"), SkillCreator.AGENT);

        admin.accept("send-digest");

        assertEquals(List.of("digest-1", "digest-2", "send-digest"), injected());
    }

    @Test
    void onlyWhatTheAgentWroteAndUsesIsCompared() throws IOException {
        save("agent", "pinned", "archived", "scripted");
        store.setPinned("pinned", true);
        store.setArchived("archived", true);
        store.saveScripts("scripted", Map.of("run.sh", new byte[] { 1 }), "example");
        store.save(new Skill("by-hand", "By hand", "1. Do it"), SkillCreator.UNKNOWN);
        store.save(new Skill("installed", "Installed", "1. Do it"), SkillCreator.INSTALLED);
        store.save(new Skill("long", "Long", "x".repeat(LatestTurn.MAX_CHARS + 1)), SkillCreator.AGENT);
        store.learn(new Skill("proposed", "Proposed", "1. Do it"));
        store.learn(new Skill("learned", "Learned", "1. Do it"));
        store.accept("learned");
        List<String> all = store.inventory().stream().map(SkillInfo::name).toList();
        close = all.stream().flatMap(one -> all.stream().filter(other -> one.compareTo(other) < 0)
                .map(other -> new Pair(one, other, 0.8))).toList();
        answers.add("NONE");

        job.curateNow();

        assertEquals(1, prompts.size());
        assertTrue(prompts.getFirst().contains("Skill 1: agent (") && prompts.getFirst().contains("Skill 2: learned (")
                && !prompts.getFirst().contains("Skill 3: "), prompts.getFirst());
    }

    @Test
    void whatWasFoundDifferentIsAskedAgainOnlyOnceItsTextChanges() throws IOException {
        save("digest-1", "digest-2");
        close = List.of(new Pair("digest-1", "digest-2", 0.9));
        answers.add("NONE");
        job.curateNow();
        restart();
        job.curateNow();
        assertEquals(1, prompts.size());

        store.save(new Skill("digest-2", "About digest-2", "1. Another way"), SkillCreator.AGENT);
        answers.add("NONE");
        job.curateNow();
        assertEquals(2, prompts.size());
        assertEquals(1, JsonMapper.shared().readTree(Files.readString(root.resolve("state").resolve(SkillMerges.FILE_NAME)))
                .path("different").size(), "the answer about the earlier text is forgotten");
    }

    @Test
    void anAnswerThatCannotBeReadDecidesNothing() {
        save("digest-1", "digest-2");
        close = List.of(new Pair("digest-1", "digest-2", 0.9));
        List<String> unreadable = List.of("", "I think they are the same.", DIGEST.formatted(""), DIGEST.formatted("3"),
                DIGEST.formatted("1"), DIGEST.formatted("2").replace("NAME: Send Digest\n", ""),
                DIGEST.formatted("2").replace("DESCRIPTION: Send a digest to a channel\n", ""),
                "SAME: 2\nNAME: a\nDESCRIPTION: b");
        for (String answer : unreadable) {
            answers.add(answer);
            assertEquals(0, job.curateNow(), answer);
        }

        assertEquals(unreadable.size(), prompts.size(), "each run asks again");
        assertEquals(List.of("digest-1", "digest-2"), injected());
        assertEquals(2, store.inventory().size());
    }

    @Test
    void oneRunAsksOnlySoManyQuestions() {
        save("a1", "a2", "b1", "b2", "c1", "c2");
        close = List.of(new Pair("a1", "a2", 0.9), new Pair("b1", "b2", 0.8), new Pair("c1", "c2", 0.7));
        when(config.curation().maxCalls()).thenReturn(2);
        answers.addAll(List.of("NONE", "NONE", "NONE"));

        job.curateNow();
        assertEquals(2, prompts.size());

        job.curateNow();
        assertEquals(3, prompts.size(), "the next run goes on with what is left");
        assertTrue(prompts.getLast().contains("Skill 1: c"), prompts.getLast());
    }

    @Test
    void aGroupIsWhatIsCloseToOneSkillAndNeverAChain() {
        save("a", "center", "b", "far");
        close = List.of(new Pair("a", "center", 0.9), new Pair("center", "b", 0.8), new Pair("b", "far", 0.7));
        answers.addAll(List.of("NONE", "NONE"));

        job.curateNow();

        assertTrue(prompts.getFirst().contains("Skill 1: center (") && prompts.getFirst().contains("Skill 3: b (")
                && !prompts.getFirst().contains("far"), prompts.getFirst());
        assertTrue(prompts.getLast().contains("far") && !prompts.getLast().contains("center"), prompts.getLast());
    }

    @Test
    void aMergeTheOwnerDeletedIsNotProposedAgainForAWhile() {
        mergeTwo();
        admin.deleteSkill("send-digest");
        job.curateNow();
        now = now.plus(SkillMerges.DECLINED_FOR).minusSeconds(60);
        restart();
        job.curateNow();
        assertEquals(1, prompts.size());
        assertEquals(List.of("digest-1", "digest-2"), injected());

        now = now.plus(Duration.ofMinutes(2));
        answers.add("NONE");
        job.curateNow();
        assertEquals(2, prompts.size());
    }

    @Test
    void anotherSkillWithTheNameOfADeletedProposalReplacesNothing() {
        mergeTwo();
        store.delete("send-digest");
        store.save(new Skill("send-digest", "By hand", "1. Do it"), SkillCreator.UNKNOWN);
        assertFalse(merges.isMerge(info("send-digest")));

        job.curateNow();

        assertEquals(List.of("digest-1", "digest-2", "send-digest"), injected());
    }

    @Test
    void theNameOfASkillThatExistsIsNeverTaken() {
        save("digest-1", "digest-2");
        store.save(new Skill("Send_Digest", "By hand", "1. Mine"), SkillCreator.UNKNOWN);
        close = List.of(new Pair("digest-1", "digest-2", 0.9));
        answers.add(DIGEST.formatted("2"));

        assertEquals(0, job.curateNow());

        assertEquals(3, store.inventory().size());
        assertFalse(merges.isOpen("digest-1"));
    }

    @Test
    void whatMayNotBeInASkillIsNotProposedNorAskedAgain() {
        save("digest-1", "digest-2");
        close = List.of(new Pair("digest-1", "digest-2", 0.9));
        answers.add(DIGEST.formatted("2").replace("<channel>", "123456789012345678"));

        assertEquals(0, job.curateNow());
        assertEquals(0, job.curateNow());

        assertEquals(1, prompts.size());
        assertEquals(2, store.inventory().size());
    }

    @Test
    void theMarkOfWhatCameFromOutsideStaysOnTheMergedSkill() {
        save("digest-1");
        store.save(new Skill("digest-2", "About digest-2", OutsideMarks.onSkill("1. Do it")), SkillCreator.AGENT);
        close = List.of(new Pair("digest-1", "digest-2", 0.9));
        answers.add(DIGEST.formatted("2"));

        job.curateNow();

        assertTrue(OutsideMarks.isIn(store.get("send-digest").orElseThrow().body()));
    }

    @Test
    void aSkillTheOwnerRestoredIsNotMergedAgainIntoTheSameOne() {
        mergeTwo();
        admin.accept("send-digest");

        assertTrue(admin.setArchived("digest-1", false));

        assertEquals(List.of("digest-1", "send-digest"), injected());
        assertTrue(merges.replacementOf("digest-1").isEmpty());
        close = List.of(new Pair("digest-1", "send-digest", 0.9));
        restart();
        job.curateNow();
        assertEquals(1, prompts.size());
    }

    @Test
    void aBusyModelEndsTheRunAndAFailingOneIsReported() {
        save("digest-1", "digest-2");
        close = List.of(new Pair("digest-1", "digest-2", 0.9));
        doThrow(new BulkheadException("busy")).when(model).chat(anyString());
        assertEquals(0, job.curateNow());

        doThrow(new IllegalStateException("no embedding model")).when(similarity).pairs(any());
        assertThrows(IllegalStateException.class, () -> job.curateNow());
    }

    @Test
    void aFileThatCannotBeReadArchivesNothing() throws IOException {
        mergeTwo();
        Files.writeString(root.resolve("state").resolve(SkillMerges.FILE_NAME), "{\"merges\":[{}]}");
        restart();

        assertTrue(admin.accept("send-digest"));

        assertEquals(List.of("digest-1", "digest-2", "send-digest"), injected());
    }

    @Test
    void aMergeTakesNoRoomOfWhatMayBeLearnedInADay() {
        mergeTwo();
        ExtractionBudget budget = new ExtractionBudget(store, merges, 1, Clock.systemUTC());
        assertFalse(budget.isSpent());

        admin.accept("send-digest");
        assertFalse(budget.isSpent(), "nor once it was accepted");

        store.learn(new Skill("learned", "Learned", "1. Do it"));
        assertTrue(budget.isSpent());
    }

    private void mergeTwo() {
        save("digest-1", "digest-2");
        close = List.of(new Pair("digest-1", "digest-2", 0.9));
        answers.add(DIGEST.formatted("2"));
        assertEquals(1, job.curateNow());
    }

    private void save(String... names) {
        for (String name : names) {
            store.save(new Skill(name, "About " + name, "1. Do " + name), SkillCreator.AGENT);
        }
    }

    private static List<Pair> around(String center, String... names) {
        return Arrays.stream(names).filter(name -> !name.equals(center)).map(name -> new Pair(center, name, 0.8)).toList();
    }

    private List<String> injected() {
        return store.index().stream().map(skill -> skill.name()).sorted().toList();
    }

    private SkillInfo info(String name) {
        return store.inventory().stream().filter(skill -> skill.name().equals(name)).findFirst().orElseThrow();
    }

    private Map<String, SkillState> states() {
        return store.inventory().stream().collect(Collectors.toMap(SkillInfo::name, SkillInfo::state));
    }

    private List<Skill> bodies() {
        return store.inventory().stream().map(skill -> store.get(skill.name()).orElseThrow()).toList();
    }
}
