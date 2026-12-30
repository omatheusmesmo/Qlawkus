package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillSimilarity;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

/** A skill the agent saves with its tool under a new name, when one that exists may already cover it. */
class RepeatedSkillTest {

    private static final String SAVED = "Saved skill: daily-news";

    private final InMemorySkillStore store = new InMemorySkillStore();
    private final SkillSimilarity similarity = mock(SkillSimilarity.class);
    private final Clock clock = mock(Clock.class);
    private final ManageSkillTool tool = new ManageSkillTool(store, null,
            new OutsideContent(new ToolAccessRegistry(List.of())), SkillGuards.withoutSecrets(), similarity, clock);
    private Instant now = Instant.parse("2026-12-30T12:00:00Z");

    @BeforeEach
    void aSkillThatIsCloseToEveryNewOne() {
        when(clock.instant()).thenAnswer(call -> now);
        store.save(new Skill("post-digest", "Post a digest", "1. Post it"), SkillCreator.AGENT);
        when(similarity.nearest(any())).thenAnswer(call -> store.inventory().stream()
                .filter(skill -> skill.name().equals("post-digest")).findFirst());
    }

    @Test
    void theFirstCallAsksAndTheSameCallAgainSaves() {
        String question = save("daily-news", "chat");

        assertTrue(question.startsWith("Not saved: the skill 'post-digest' (Post a digest) may already cover this."), question);
        assertTrue(question.contains("call again with its name") && question.contains("same call again"), question);
        assertTrue(store.get("daily-news").isEmpty());

        assertEquals(SAVED, save("daily-news", "chat"));
        assertTrue(store.get("daily-news").isPresent());
    }

    @Test
    void theAnswerIsGoodForOneCallInItsOwnConversationAndForAWhile() {
        save("daily-news", "chat");
        assertAsks("daily-news", "another chat");
        assertAsks("weekly-news", "chat");

        assertEquals(SAVED, save("daily-news", "chat"));
        store.delete("daily-news");
        assertAsks("daily-news", "chat");

        now = now.plus(SecondCalls.MAX_AGE).plusSeconds(1);
        assertAsks("daily-news", "chat");
    }

    @Test
    void onlySoManyQuestionsAreRemembered() {
        save("daily-news", "chat");
        for (int i = 0; i < SecondCalls.MAX; i++) {
            save("news-" + i, "chat");
        }

        assertAsks("daily-news", "chat");
    }

    @Test
    void aSkillThatIsNotTheAgentsIsNotOfferedForChange() {
        store.setPinned("post-digest", true);

        String question = save("daily-news", "chat");

        assertTrue(question.contains("not yours to replace") && !question.contains("call again with its name"), question);
    }

    @Test
    void anUpdateIsNeverComparedAndWithoutAnEmbeddingModelTheSkillIsSaved() {
        assertEquals("Saved skill: post-digest", save("post-digest", "chat"));
        verify(similarity, never()).nearest(any());

        when(similarity.nearest(any())).thenThrow(new IllegalStateException("no embedding model"));
        assertEquals(SAVED, save("daily-news", "chat"));
    }

    @Test
    void nothingCloseIsSavedAtOnce() {
        when(similarity.nearest(any())).thenReturn(Optional.empty());

        assertEquals(SAVED, save("daily-news", "chat"));
    }

    private void assertAsks(String name, String chat) {
        String answer = save(name, chat);
        assertTrue(answer.startsWith("Not saved: "), answer);
    }

    private String save(String name, String chat) {
        return tool.createOrUpdateSkill(name, "Send the news", "1. Send it", chat);
    }
}
