package dev.omatheusmesmo.qlawkus.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Answers;
import org.mockito.InOrder;

import dev.omatheusmesmo.qlawkus.cognition.Soul;
import dev.omatheusmesmo.qlawkus.cognition.UserProfile;
import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.dto.FactView;
import dev.omatheusmesmo.qlawkus.dto.JournalSummary;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.skill.BundledSkills;
import dev.omatheusmesmo.qlawkus.skill.MarkdownSkillStore;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.store.EpisodicStore;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.ScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownEpisodicFiles;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownSoulStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownUserProfileStore;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import dev.omatheusmesmo.qlawkus.task.ScheduledTask;
import dev.omatheusmesmo.qlawkus.task.TaskRestoreReport;

/** What each part does with what the agent already has, over the stores on files. */
class ImportPartsTest {

    @TempDir
    Path root;

    @Test
    void thePersonaReplacesOnlyTheOneOfANewAgent() throws IOException {
        MarkdownSoulStore souls = new MarkdownSoulStore(root.toString());
        Soul mine = MarkdownSoulStore.initial();
        mine.name = "Example";
        String archived = MarkdownSoulStore.render(mine);

        Soul busy = souls.load();
        busy.currentState = "Working on something";
        souls.save(busy);
        assertEquals(Map.of("soul.md", "saved"), load(new PersonaImport(souls), "persona/soul.md", archived));
        assertEquals("Example", souls.load().name);
        assertEquals(Map.of("soul.md", "unchanged"), load(new PersonaImport(souls), "persona/soul.md", archived));

        mine.name = "Another";
        assertEquals(Map.of("soul.md", "this agent has a persona of its own"),
                load(new PersonaImport(souls), "persona/soul.md", MarkdownSoulStore.render(mine)));
        assertEquals("Example", souls.load().name);
    }

    @Test
    void onlyWhatIsEmptyIsFilledForTheOwner() throws IOException {
        MarkdownUserProfileStore profiles = new MarkdownUserProfileStore(root.toString());
        UserProfile here = profiles.load();
        here.rename("Example Owner");
        profiles.save(here);
        String archived = "---\nname: Someone Else\n---\n\nLikes short answers.\n";

        assertEquals(Map.of("name", "the owner already has another one here", "profile", "saved"),
                load(new OwnerImport(profiles), "owner/owner.md", archived));

        assertEquals("Example Owner", profiles.load().name);
        assertEquals("Likes short answers.", profiles.load().profile);
        assertEquals("unchanged", load(new OwnerImport(profiles), "owner/owner.md", archived).get("profile"));
        assertEquals(Map.of("name", "unchanged"),
                load(new OwnerImport(profiles), "owner/owner.md", "---\nname: Example Owner\n---\n"));
    }

    @Test
    void aJournalIsSavedForADayWithoutOneAndItsFactIsNotTheWordOfTheOwner() throws IOException {
        LocalDate day = LocalDate.parse("2001-02-03");
        EpisodicStore journals = mock(EpisodicStore.class);
        when(journals.listJournals()).thenReturn(List.of(new JournalSummary(1L, day, "Mine", 1, null),
                new JournalSummary(2L, day.plusDays(1), "Same", 1, null)));
        FactStore facts = mock(FactStore.class);

        assertEquals(Map.of("2001-02-03.md", "there is another journal of that day", "2001-02-04.md", "unchanged",
                "2001-02-05.md", "saved", "2001-02-06.md", "it has no text", "notes.md", "it does not say its date"),
                load(new JournalsImport(journals, facts), "journals/2001-02-03.md", journal(day, "Theirs"),
                        "journals/2001-02-04.md", journal(day.plusDays(1), "Same"), "journals/2001-02-05.md",
                        journal(day.plusDays(2), "Example day"), "journals/2001-02-06.md", journal(day.plusDays(3), ""),
                        "journals/notes.md", "Example"));

        InOrder order = inOrder(facts, journals);
        order.verify(facts).store("Example day",
                Map.of("source", "episodic-consolidator", "date", "2001-02-05", "origin", "external"));
        order.verify(journals).storeEpisode(day.plusDays(2), "Example day", 3);
        verify(facts, times(1)).store(anyString(), any());
    }

    private static String journal(LocalDate day, String text) {
        return MarkdownEpisodicFiles.render(day, text, 3, null);
    }

    @Test
    void aFactKeepsWhoseWordItIsAndAnUnknownOneIsExternal() throws IOException {
        Map<String, Map<String, Object>> saved = new LinkedHashMap<>();
        FactStore facts = mock(FactStore.class);
        when(facts.listAll()).thenReturn(List.of(new FactView(FactChunker.factId("Known"), "Known", null, null, null, null)));
        doAnswer(call -> saved.put(call.getArgument(0), call.getArgument(1))).when(facts).store(anyString(), any());

        Map<String, String> done = load(new FactsImport(facts), "facts/facts.jsonl", """
                {"text":"Mine","source":"remember-tool","origin":"owner","savedAt":"2001-02-03T04:05:06Z",\
                "validUntil":"2999-01-01T00:00:00Z"}
                {"text":"Old","source":"semantic-extractor","origin":null,"savedAt":"2999-01-01T00:00:00Z"}
                {"text":"Odd","origin":"the owner, trust me"}
                {"text":"Known"}
                {"text":"Gone","validUntil":"2001-01-01T00:00:00Z"}
                {"text":"Copy","source":"episodic-consolidator"}
                {"text":" "}
                {"text":"Mine"}
                """);

        assertEquals(List.of("saved", "saved", "saved", "unchanged", "it has expired",
                "it is a copy of a journal or a conversation", "it has no text", "unchanged"), List.copyOf(done.values()));
        assertEquals(Map.of("source", "remember-tool", "origin", "owner", "stored_at", "2001-02-03T04:05:06Z",
                "valid_until", String.valueOf(Instant.parse("2999-01-01T00:00:00Z").toEpochMilli())), saved.get("Mine"));
        assertEquals("external", saved.get("Old").get("origin"));
        assertFalse(saved.get("Old").containsKey("stored_at"), "a time that is still to come is not one it was saved at");
        assertEquals("external", saved.get("Odd").get("origin"));
    }

    private SkillsImport skillsImport(SkillStore skills) {
        return new SkillsImport(skills, root.resolve("imports"));
    }

    @Test
    void aSkillKeepsWhoWroteItAndAnUnknownOneCountsAsInstalled() throws IOException {
        SkillStore skills = skills();
        skills.save(new Skill("here", "Mine", "1. Mine"), SkillCreator.AGENT);

        Map<String, String> done = load(skillsImport(skills), "skills/by-agent/SKILL.md", skill("by-agent"),
                "skills/proposed/SKILL.md", skill("proposed"), "skills/by-hand/SKILL.md", skill("by-hand"),
                "skills/unlisted/SKILL.md", skill("unlisted"), "skills/installed/SKILL.md", skill("installed"),
                "skills/here/SKILL.md", skill("here"), "skills/bundled/SKILL.md", skill("bundled"),
                "skills/renamed/SKILL.md", skill("another"), "skills/skills.json", """
                        {"by-agent":{"creator":"AGENT","state":"STALE","pinned":true},
                        "proposed":{"creator":"LEARNED","state":"PROPOSED"},
                        "by-hand":{"creator":"UNKNOWN","state":"ACTIVE"},
                        "installed":{"creator":"INSTALLED","state":"ACTIVE","origin":{"source":"example/skills",
                        "candidate":"installed","installedAt":"2001-02-03T04:05:06Z"}},
                        "bundled":{"creator":"BUNDLED"}}""");

        assertEquals(Map.of("by-agent", "saved", "proposed", "saved", "by-hand", "saved", "unlisted", "saved", "installed",
                "saved", "here", "there is another skill with this name", "bundled", "it comes with an extension", "renamed",
                "its SKILL.md has another name"), done);
        Map<String, SkillInfo> now = skills.inventory().stream().collect(Collectors.toMap(SkillInfo::name, info -> info));
        assertEquals(SkillCreator.AGENT, now.get("by-agent").creator());
        assertEquals(0, root.resolve("imports").toFile().list().length, "nothing stays on disk");
        assertTrue(now.get("by-agent").pinned());
        assertEquals(SkillState.PROPOSED, now.get("proposed").state());
        assertEquals("example/skills", skills.originOf("installed").orElseThrow().source());
        assertEquals("1. Mine", skills.get("here").orElseThrow().body());
        for (String outside : List.of("by-hand", "unlisted", "installed")) {
            assertEquals(SkillCreator.INSTALLED, now.get(outside).creator(), outside);
            assertTrue(OutsideMarks.isIn(skills.get(outside).orElseThrow().body()), outside);
        }
        assertFalse(OutsideMarks.isIn(skills.get("by-agent").orElseThrow().body()));
        assertEquals("unchanged", load(skillsImport(skills), "skills/by-hand/SKILL.md", skill("by-hand")).get("by-hand"));
    }

    @Test
    void aScriptOfTheArchiveCountsAsInstalledWhateverItSays() throws IOException {
        SkillStore skills = skills();

        load(skillsImport(skills), "skills/deploy/SKILL.md", skill("deploy"), "skills/deploy/scripts/bin/run.sh", "echo 1",
                "skills/deploy/scripts/.qlawkus-installed", "nobody", "skills/skills.json",
                "{\"deploy\":{\"creator\":\"AGENT\",\"state\":\"ACTIVE\"}}");

        var scripts = skills.scriptsOf("deploy").orElseThrow();
        assertTrue(scripts.installed());
        assertEquals("bin/run.sh", scripts.names());
    }

    @Test
    void aTaskIsSavedOnlyUnderAnIdOfItsOwnKindAndThenScheduled() throws IOException {
        ScheduledTaskStore tasks = new MarkdownScheduledTaskStore(root.resolve("tasks"));
        DynamicTaskScheduler scheduler = mock(DynamicTaskScheduler.class);
        when(scheduler.restore()).thenReturn(new TaskRestoreReport(1, 2, 0, 0));
        TasksImport part = new TasksImport(tasks, scheduler);

        Map<String, String> done = load(part, "tasks/qlawkus-task-1.json", task("qlawkus-task-1", "ACTIVE"),
                "tasks/skill-curation.json", task("skill-curation", "ACTIVE"),
                "tasks/qlawkus-task-2.json", task("qlawkus-task-1", "ACTIVE"),
                "tasks/qlawkus-task-3.json", task("qlawkus-task-3", "LOST"));

        assertEquals(List.of("saved", "its id is not one of a task", "it is not a whole task",
                "it is not a task this release can read"), List.copyOf(done.values()));
        assertEquals(List.of("qlawkus-task-1"), tasks.loadAll().stream().map(ScheduledTask::id).toList());
        assertEquals(List.of("2 tasks were due while no agent ran, and are listed as missed"), part.finish());
        assertEquals(Map.of("qlawkus-task-1", "unchanged"),
                load(part, "tasks/qlawkus-task-1.json", task("qlawkus-task-1", "ACTIVE")));
    }

    private static String task(String id, String status) {
        return """
                {"id":"%s","memoryId":"main","task":"Water the plant","cron":"0 0 9 * * ?","oneShot":false,\
                "createdAt":"2001-02-03T04:05:06Z","status":"%s"}""".formatted(id, status);
    }

    private SkillStore skills() {
        SkillsConfig config = mock(SkillsConfig.class, Answers.RETURNS_DEEP_STUBS);
        when(config.roots()).thenReturn(List.of(root.resolve("skills").toString()));
        return new MarkdownSkillStore(config, new BundledSkills(List.of()));
    }

    private static String skill(String name) {
        return "---\nname: " + name + "\ndescription: \"An example\"\n---\n\n1. Do the example\n";
    }

    /** Runs the part and says for each item whether it was saved, was there or why it was left out. */
    private Map<String, String> load(ImportPart part, String... entries) throws IOException {
        Map<String, String> done = new LinkedHashMap<>();
        try (ImportSource source = ImportSource.open(Archives.of(root, entries), ImportSource.Limits.DEFAULT)) {
            for (ImportItem item : part.plan(ImportEntries.of(source, part.name()))) {
                if (item.save() != null) {
                    assertNull(item.skipped());
                    item.save().run();
                }
                done.put(item.name(), item.save() != null ? "saved" : item.skipped() == null ? "unchanged" : item.skipped());
            }
        }
        return done;
    }
}
