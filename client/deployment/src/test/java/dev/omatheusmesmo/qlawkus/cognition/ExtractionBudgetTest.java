package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;

class ExtractionBudgetTest {

    private static final ZoneId OWNER = ZoneId.of("America/Sao_Paulo");

    private final SkillStore skills = mock(SkillStore.class);
    private final InstantSource source = () -> this.now;
    private Instant now = Instant.parse("2026-08-21T02:59:00Z");

    @Test
    void theDayOfTheOwnerDecidesWhenThereIsRoomAgain() {
        when(skills.inventory()).thenReturn(List.of(skill(SkillCreator.LEARNED, "2026-08-20T03:00:00Z"),
                skill(SkillCreator.LEARNED, "2026-08-20T23:00:00Z")));

        assertTrue(budget(2).isSpent(), "the next day in UTC is still the same evening for the owner");
        assertFalse(budget(3).isSpent());

        now = Instant.parse("2026-08-21T03:00:00Z");
        assertFalse(budget(1).isSpent(), "yesterday no longer counts");
    }

    @Test
    void onlyWhatWasLearnedCounts() {
        when(skills.inventory()).thenReturn(List.of(skill(SkillCreator.AGENT, "2026-08-20T23:00:00Z"),
                skill(SkillCreator.INSTALLED, "2026-08-20T23:00:00Z"), skill(SkillCreator.LEARNED, null)));

        assertFalse(budget(1).isSpent());
        assertTrue(budget(0).isSpent(), "zero never has room");
    }

    private ExtractionBudget budget(int maxPerDay) {
        return new ExtractionBudget(skills, mock(SkillMerges.class), maxPerDay, source.withZone(OWNER));
    }

    private static SkillInfo skill(SkillCreator creator, String createdAt) {
        return new SkillInfo("example", "Example", SkillState.PROPOSED, creator,
                createdAt == null ? null : Instant.parse(createdAt), null, 0, false);
    }
}
