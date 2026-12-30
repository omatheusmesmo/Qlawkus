package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;

/** Which skills one answer of the model may delete. */
class SkillCurationJobRemovesTest {

    private final InMemorySkillStore store = new InMemorySkillStore();
    private final ChatModel model = mock(ChatModel.class);
    private final SkillCurationJob job = new SkillCurationJob(mock(AgentMeters.class), model, store,
            mock(SkillsConfig.class), mock(ActivityLog.class));

    @Test
    void onlyWhatTheAgentWroteAndTheOwnerDidNotPinIsDeleted() {
        List<String> prompts = new ArrayList<>();
        when(model.chat(anyString())).thenAnswer(call -> {
            prompts.add(call.getArgument(0));
            return "agent\nlearned\npinned\ninstalled\nhand";
        });
        save("agent", SkillCreator.AGENT);
        save("learned", SkillCreator.LEARNED);
        save("pinned", SkillCreator.AGENT);
        store.setPinned("pinned", true);
        save("installed", SkillCreator.INSTALLED);
        save("hand", SkillCreator.UNKNOWN);

        assertEquals(2, job.curateNow());

        assertEquals(List.of("hand", "installed", "pinned"), store.inventory().stream().map(skill -> skill.name()).sorted()
                .toList());
        assertTrue(prompts.getFirst().contains("- hand: about hand (keep)"), prompts.getFirst());
        assertFalse(prompts.getFirst().contains("about agent (keep)"));
    }

    @Test
    void withNothingToDeleteTheModelIsNotAsked() {
        save("installed", SkillCreator.INSTALLED);
        save("hand", SkillCreator.UNKNOWN);

        assertEquals(0, job.curateNow());

        verify(model, never()).chat(anyString());
    }

    private void save(String name, SkillCreator creator) {
        store.save(new Skill(name, "about " + name, "1. Do it"), creator);
    }
}
