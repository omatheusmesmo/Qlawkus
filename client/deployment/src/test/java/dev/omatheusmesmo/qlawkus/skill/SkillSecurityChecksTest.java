package dev.omatheusmesmo.qlawkus.skill;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class SkillSecurityChecksTest {

    private static final SkillChanges CHANGED = new SkillChanges(List.of(), List.of("scripts/run.sh"), List.of());
    private static final SkillChanges INTACT = new SkillChanges(List.of(), List.of(), List.of());

    private final SkillStore skills = mock(SkillStore.class);

    private Optional<String> finding() {
        return new SkillSecurityChecks(skills).checks().getFirst().finding().get();
    }

    private static SkillInfo info(String name) {
        return new SkillInfo(name, "", SkillState.ARCHIVED, SkillCreator.INSTALLED, null, null, 0, false);
    }

    @Test
    void namesTheSkillsWhoseFilesChangedAndNoOther() {
        when(skills.inventory()).thenReturn(List.of(info("intact"), info("unknown")));
        when(skills.changesSinceInstall("intact")).thenReturn(Optional.of(INTACT));
        when(skills.changesSinceInstall("unknown")).thenReturn(Optional.empty());
        assertEquals(Optional.empty(), finding());

        when(skills.inventory()).thenReturn(List.of(info("intact"), info("unknown"), info("one"), info("two")));
        when(skills.changesSinceInstall("one")).thenReturn(Optional.of(CHANGED));
        when(skills.changesSinceInstall("two")).thenReturn(Optional.of(CHANGED));
        assertEquals(Optional.of("skills=one,two"), finding());
    }

    @Test
    void aLongListIsCut() {
        List<SkillInfo> many = IntStream.range(0, 7).mapToObj(i -> info("s" + i)).toList();
        when(skills.inventory()).thenReturn(many);
        many.forEach(skill -> when(skills.changesSinceInstall(skill.name())).thenReturn(Optional.of(CHANGED)));

        assertEquals(Optional.of("skills=s0,s1,s2,s3,s4,and 2 more"), finding());
    }
}
