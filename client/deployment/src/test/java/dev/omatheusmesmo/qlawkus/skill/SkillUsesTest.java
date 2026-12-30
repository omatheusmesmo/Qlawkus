package dev.omatheusmesmo.qlawkus.skill;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;

/** Looking at a skill is not using it: only acting after its instructions were read is. */
class SkillUsesTest {

    private static final ToolExecutionRequest VIEW = call("viewSkill", "{\"name\": \" triage \"}");
    private static final ToolExecutionRequest ACT = call("runCommand", "{\"command\": \"ls\"}");

    @Test
    void aSkillThatWasOnlyLookedAtWasNotUsed() {
        assertEquals(Set.of(), followed(VIEW));
        assertEquals(Set.of(), followed(VIEW, VIEW));
        assertEquals(Set.of(), followed(ACT, VIEW));
        assertEquals(Set.of(), followed(VIEW, call("createOrUpdateSkill", "{\"name\": \"triage\"}")));
        assertEquals(Set.of(), followed(VIEW, call("deleteSkill", "{\"name\": \"triage\"}")));
    }

    @Test
    void readingAScriptIsNotLoadingTheInstructions() {
        ToolExecutionRequest script = call("viewSkill", "{\"name\": \"triage\", \"script\": \"run.sh\"}");

        assertEquals(Set.of(), followed(script, ACT));
        assertEquals(Set.of("triage"), followed(VIEW, script, ACT));
        assertEquals(Set.of("triage"), followed(call("viewSkill", "{\"name\": \"triage\", \"script\": \"\"}"), ACT));
    }

    @Test
    void aSkillThatWasLoadedAndActedOnWasUsed() {
        assertEquals(Set.of("triage"), followed(VIEW, ACT, ACT));
        assertEquals(Set.of("triage", "deploy"), followed(VIEW, call("viewSkill", "{\"name\": \"deploy\"}"), ACT));
    }

    @Test
    void whatWasCalledTogetherWithTheViewWasChosenBeforeReadingIt() {
        List<ChatMessage> together = List.of(UserMessage.from("triage it"), AiMessage.from(VIEW, ACT), AiMessage.from("done"));

        assertEquals(Set.of(), SkillUses.followed(together));
    }

    @Test
    void theRunOfAScriptIsNotCountedAgainForItsOwnSkill() {
        ToolExecutionRequest run = call("runSkillScript", "{\"skill\": \"triage\", \"script\": \"run.sh\"}");
        ToolExecutionRequest installed = call("runInstalledSkillScript", "{\"skill\": \"triage\", \"script\": \"a\"}");

        assertEquals(Set.of(), followed(VIEW, run, installed));
        assertEquals(Set.of("deploy"), followed(VIEW, call("viewSkill", "{\"name\": \"deploy\"}"), run));
    }

    @Test
    void onlyASkillThatExistsIsCountedAndAFailureStaysHere() {
        SkillStore store = mock(SkillStore.class);
        when(store.get("triage")).thenReturn(Optional.of(new Skill("triage", "Triage", "Sort it")));
        doThrow(new IllegalStateException("disk full")).when(store).recordUse("triage");

        new SkillUses(store)
                .recordFollowed(turn(VIEW, call("viewSkill", "{\"name\": \"*\"}"), call("viewSkill", "not json"), ACT));

        verify(store).recordUse("triage");
        verify(store, never()).recordUse("*");
        verify(store, never()).recordUse("");
    }

    @Test
    void aTurnWithoutToolsTouchesNoSkill() {
        SkillStore store = mock(SkillStore.class);

        new SkillUses(store).recordFollowed(turn());

        verify(store, never()).recordUse(anyString());
    }

    private static Set<String> followed(ToolExecutionRequest... steps) {
        return SkillUses.followed(turn(steps));
    }

    private static List<ChatMessage> turn(ToolExecutionRequest... steps) {
        return Stream.concat(Stream.concat(Stream.of(UserMessage.from("triage it")), Stream.of(steps).map(AiMessage::from)),
                Stream.of(AiMessage.from("done"))).toList();
    }

    private static ToolExecutionRequest call(String name, String arguments) {
        return ToolExecutionRequest.builder().id(name).name(name).arguments(arguments).build();
    }
}
