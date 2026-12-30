package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

class SkillToolsTest {

    @Test
    void viewSkill_returnsBody_orNotFound() {
        InMemorySkillStore store = new InMemorySkillStore();
        store.save(new Skill("triage-inbox", "Triage inbox", "1. Open\n2. Sort"));
        ViewSkillTool tool = new ViewSkillTool(store, null);

        assertTrue(tool.viewSkill("triage-inbox", null).contains("Sort"));
        assertTrue(tool.viewSkill("missing", null).contains("No skill named"));
    }

    @Test
    void viewSkill_listsEveryNameOnRequest() {
        InMemorySkillStore store = new InMemorySkillStore();
        store.save(new Skill("bravo", "second", "b"));
        store.save(new Skill("alpha", "first", "a"));

        assertEquals("alpha\nbravo", new ViewSkillTool(store, null).viewSkill("*", null));
    }

    @Test
    void createOrUpdateSkill_savesToStore() {
        InMemorySkillStore store = new InMemorySkillStore();
        ManageSkillTool tool = new ManageSkillTool(store, null, new OutsideContent(new ToolAccessRegistry(List.of())),
                SkillGuards.withoutSecrets(), SkillGuards.withoutSimilarity());

        String result = tool.createOrUpdateSkill("post-update", "Post weekly update", "do it", "chat");
        assertEquals("Saved skill: post-update", result);
        assertTrue(store.get("post-update").isPresent());
        assertEquals("Post weekly update", store.get("post-update").get().description());
    }

    @Test
    void aSkillWithAnIdIsRefusedWithTheReasonAndKeptWithAPlaceholder() {
        InMemorySkillStore store = new InMemorySkillStore();
        ManageSkillTool tool = new ManageSkillTool(store, null, new OutsideContent(new ToolAccessRegistry(List.of())),
                SkillGuards.withoutSecrets(), SkillGuards.withoutSimilarity());

        String refused = tool.createOrUpdateSkill("post-update", "Post it", "1. Post to 123456789012345678", "chat");
        assertTrue(refused.startsWith("Not saved: ") && refused.contains("<channel-id>"), refused);
        assertTrue(store.isEmpty());

        assertEquals("Saved skill: post-update",
                tool.createOrUpdateSkill("post-update", "Post it", "1. Post to <channel-id>, which the owner names", "chat"));
    }

    @Test
    void createOrUpdateSkill_rejectsBlankName() {
        ManageSkillTool tool = new ManageSkillTool(new InMemorySkillStore(), null, null, SkillGuards.withoutSecrets(),
                SkillGuards.withoutSimilarity());
        assertTrue(tool.createOrUpdateSkill("  ", "d", "b", "chat").contains("non-empty name"));
    }

    @Test
    void deleteSkill_removesOrReportsMissing() {
        InMemorySkillStore store = new InMemorySkillStore();
        store.save(new Skill("temp", "temporary", "body"));
        ManageSkillTool tool = new ManageSkillTool(store, null, new OutsideContent(new ToolAccessRegistry(List.of())),
                SkillGuards.withoutSecrets(), SkillGuards.withoutSimilarity());

        assertEquals("Deleted skill: temp", tool.deleteSkill("temp"));
        assertFalse(store.get("temp").isPresent());
        assertTrue(tool.deleteSkill("temp").contains("No skill named"));
    }
}
