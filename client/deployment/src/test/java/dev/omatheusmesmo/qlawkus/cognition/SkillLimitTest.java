package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.task.OwnerChat;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;

class SkillLimitTest {

    @TempDir
    Path root;

    private final List<SkillInfo> known = new ArrayList<>();
    private final List<MessageCardReadyEvent> notices = new ArrayList<>();
    private final SkillStore skills = mock(SkillStore.class);
    private final OwnerChatDirectory chats = mock(OwnerChatDirectory.class);
    private SkillLimit limit;

    @BeforeEach
    void aLimitOfThree() {
        when(skills.inventory()).thenAnswer(call -> List.copyOf(known));
        when(chats.mostRecent()).thenReturn(Optional.of(new OwnerChat("discord", "chat", Instant.EPOCH)));
        limit = restarted();
    }

    @Test
    void everySkillCountsExceptTheOnesInsideAnExtension() {
        add(SkillState.ACTIVE, SkillCreator.UNKNOWN);
        add(SkillState.PROPOSED, SkillCreator.LEARNED);
        add(SkillState.ACTIVE, SkillCreator.BUNDLED);
        assertFalse(limit.stopsLearning());
        assertTrue(notices.isEmpty());

        add(SkillState.ARCHIVED, SkillCreator.INSTALLED);
        assertTrue(limit.stopsLearning());
    }

    @Test
    void theOwnerIsToldOnceAlsoAcrossARestart() {
        fill();
        assertTrue(limit.stopsLearning());
        assertTrue(limit.stopsLearning());
        assertEquals(1, notices.size());
        assertEquals("discord", notices.getFirst().providerId());
        assertEquals("chat", notices.getFirst().chatId());

        notices.getFirst().onDelivered().run();
        assertTrue(restarted().stopsLearning());
        assertEquals(1, notices.size());
    }

    @Test
    void theOwnerIsToldAgainWhenTheLimitIsReachedAgain() {
        fill();
        limit.stopsLearning();
        notices.getFirst().onDelivered().run();

        SkillInfo last = known.removeLast();
        assertFalse(limit.stopsLearning());
        known.add(last);

        assertTrue(restarted().stopsLearning());
        assertEquals(2, notices.size());
        assertTrue(limit.stopsLearning());
        assertEquals(3, notices.size(), "the same instance tells again too");
    }

    @Test
    void aNoticeThatArrivesAfterTheNumberFellIsNotRemembered() {
        fill();
        limit.stopsLearning();
        SkillInfo last = known.removeLast();
        limit.stopsLearning();
        notices.getFirst().onDelivered().run();
        known.add(last);

        restarted().stopsLearning();

        assertEquals(2, notices.size());
    }

    @Test
    void aNoticeThatDidNotArriveIsSentAfterARestart() {
        fill();
        limit.stopsLearning();

        restarted().stopsLearning();

        assertEquals(2, notices.size());
    }

    @Test
    void withNoChatYetTheOwnerIsToldOnceThereIsOne() {
        when(chats.mostRecent()).thenReturn(Optional.empty());
        fill();
        assertTrue(limit.stopsLearning());
        assertTrue(notices.isEmpty());

        when(chats.mostRecent()).thenReturn(Optional.of(new OwnerChat("discord", "chat", Instant.EPOCH)));
        limit.stopsLearning();
        assertEquals(1, notices.size());
    }

    private SkillLimit restarted() {
        return new SkillLimit(skills, 3, root.resolve("state").resolve(SkillLimit.MARKER), chats, notices::add);
    }

    private void fill() {
        while (known.size() < 3) {
            add(SkillState.ACTIVE, SkillCreator.AGENT);
        }
    }

    private void add(SkillState state, SkillCreator creator) {
        known.add(new SkillInfo("skill-" + known.size(), "Example", state, creator, null, Instant.EPOCH, 0, false));
    }
}
