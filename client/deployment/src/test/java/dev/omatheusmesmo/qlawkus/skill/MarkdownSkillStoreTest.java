package dev.omatheusmesmo.qlawkus.skill;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Answers;

import dev.omatheusmesmo.qlawkus.config.SkillsConfig;

class MarkdownSkillStoreTest {

    @TempDir
    Path tempDir;

    private MarkdownSkillStore storeWithRoots(Path... roots) {
        List<String> rootStrings = Arrays.stream(roots).map(Path::toString).toList();
        SkillsConfig config = mock(SkillsConfig.class, Answers.RETURNS_DEEP_STUBS);
        when(config.roots()).thenReturn(rootStrings);
        when(config.proposals().promoteAfterUses()).thenReturn(2);
        return new MarkdownSkillStore(config, new BundledSkills(List.of()));
    }

    @Test
    void saveAndGet_roundTrip() {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        store.save(new Skill("triage-inbox", "Triage the owner's inbox",
                "1. Open inbox\n2. Sort by sender"));

        Optional<Skill> loaded = store.get("triage-inbox");
        assertTrue(loaded.isPresent());
        assertEquals("Triage the owner's inbox", loaded.get().description());
        assertTrue(loaded.get().body().contains("Sort by sender"));
    }

    @Test
    void index_listsNameAndDescription() {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        store.save(new Skill("post-weekly-update", "Post the weekly status update", "do it"));

        List<SkillSummary> index = store.index();
        assertEquals(1, index.size());
        assertEquals("post-weekly-update", index.get(0).name());
        assertEquals("Post the weekly status update", index.get(0).description());
    }

    @Test
    void index_isSortedWithinARootWhateverOrderTheFileSystemListsIt() throws IOException {
        List<String> names = List.of("mail", "agenda", "zeta", "build", "notes", "review", "deploy", "triage");
        for (String name : names) {
            writeSkill(tempDir, name, name);
        }

        assertEquals(names.stream().sorted().toList(),
                storeWithRoots(tempDir).index().stream().map(SkillSummary::name).toList());
    }

    @Test
    void index_saysWhenASkillWasLastActiveAndWhetherItIsPinned() throws IOException {
        writeSkill(tempDir, "never-used", "written long ago");
        Files.setLastModifiedTime(tempDir.resolve("never-used").resolve("SKILL.md"), FileTime.from(Instant.EPOCH));
        writeSkill(tempDir, "used", "written long ago too");
        Files.setLastModifiedTime(tempDir.resolve("used").resolve("SKILL.md"), FileTime.from(Instant.EPOCH));
        MarkdownSkillStore store = storeWithRoots(tempDir);

        store.recordUse("used");
        store.setPinned("used", true);

        List<SkillSummary> index = store.index();
        assertEquals(Instant.EPOCH, index.get(0).lastActiveAt());
        assertFalse(index.get(0).pinned());
        assertTrue(index.get(1).lastActiveAt().isAfter(Instant.EPOCH));
        assertTrue(index.get(1).pinned());
    }

    @Test
    void aRecordedOriginSurvivesReopeningTheStore() {
        storeWithRoots(tempDir).save(new Skill("triage", "Triage", "body"));
        storeWithRoots(tempDir).recordOrigin("triage", new SkillOrigin("acme/skills", "triage", 1_700_000_000_000L));

        Optional<SkillOrigin> reopened = storeWithRoots(tempDir).originOf("triage");

        assertEquals(Optional.of(new SkillOrigin("acme/skills", "triage", 1_700_000_000_000L)), reopened);
    }

    @Test
    void aSkillRewrittenWithoutItsSourceLosesTheRecordedOrigin() {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        store.save(new Skill("triage", "Triage", "body"));
        store.recordOrigin("triage", new SkillOrigin("acme/skills", null, 1L));

        store.save(new Skill("triage", "Triage", "rewritten by the agent"));

        assertTrue(store.originOf("triage").isEmpty());
    }

    @Test
    void aSidecarWrittenBeforeOriginsExistedStillLoads() throws IOException {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        store.save(new Skill("triage", "Triage", "body"));
        Files.writeString(tempDir.resolve(".qlawkus-usage.json"),
                "{\"triage\":{\"lastUsedEpochMs\":0,\"useCount\":0,\"state\":\"ACTIVE\",\"pinned\":false}}",
                StandardCharsets.UTF_8);

        MarkdownSkillStore reopened = storeWithRoots(tempDir);

        assertTrue(reopened.originOf("triage").isEmpty());
        assertTrue(reopened.get("triage").isPresent());
    }

    @Test
    void whatTheAgentLearnedWaitsOutsideTheIndexUntilItIsAccepted() {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        store.learn(new Skill("post-digest", "Post a digest", "1. Post it"));

        SkillInfo waiting = info(storeWithRoots(tempDir), "post-digest");
        assertEquals(SkillState.PROPOSED, waiting.state());
        assertEquals(SkillCreator.LEARNED, waiting.creator());
        assertTrue(waiting.createdAt().isAfter(Instant.now().minusSeconds(60)));
        assertFalse(inIndex(store, "post-digest"));
        assertTrue(store.get("post-digest").isPresent(), "it can be read by its name");

        assertTrue(store.accept("post-digest"));
        assertTrue(inIndex(store, "post-digest"));
        assertFalse(store.accept("post-digest"), "there is no proposal left");
        assertFalse(store.accept("never-heard-of"));
    }

    @Test
    void anImprovementLeavesTheSkillWhereItWas() {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        store.learn(new Skill("waiting", "Waits", "1. One"));
        store.save(new Skill("active", "Active", "1. One"), SkillCreator.AGENT);

        store.learn(new Skill("waiting", "Waits", "1. Two"));
        store.learn(new Skill("active", "Active", "1. Two"));

        assertEquals(SkillState.PROPOSED, info(store, "waiting").state());
        assertEquals("1. Two", store.get("waiting").orElseThrow().body());
        assertEquals(SkillState.ACTIVE, info(store, "active").state());
        assertEquals(SkillCreator.AGENT, info(store, "active").creator());
    }

    @Test
    void aSkillOfSomeoneElseWaitsForTheOwnerHoweverOftenItIsUsed() {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        store.propose(new Skill("post-digest", "Post a digest", "1. Post it"));

        for (int use = 0; use < 3; use++) {
            store.recordUse("post-digest");
        }

        assertEquals(SkillState.PROPOSED, info(store, "post-digest").state());
        assertEquals(SkillCreator.INSTALLED, info(store, "post-digest").creator());
        assertTrue(store.changesSinceInstall("post-digest").orElseThrow().isEmpty());
        assertTrue(store.accept("post-digest"));
        assertTrue(inIndex(store, "post-digest"));
        assertThrows(IllegalStateException.class,
                () -> store.propose(new Skill("post-digest", "Other", "1. Other")));
        assertEquals("1. Post it", store.get("post-digest").orElseThrow().body());
    }

    @Test
    void aProposalBecomesActiveOnItsSecondUse() {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        store.learn(new Skill("post-digest", "Post a digest", "1. Post it"));

        store.recordUse("post-digest");
        assertEquals(SkillState.PROPOSED, info(store, "post-digest").state());

        store.recordUse("post-digest");
        assertEquals(SkillState.ACTIVE, info(store, "post-digest").state());
        assertEquals(2, info(store, "post-digest").uses());
    }

    @Test
    void onlyAProposalNobodyTookUpIsDeleted() throws IOException {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        for (String name : List.of("forgotten", "used", "pinned", "young")) {
            store.learn(new Skill(name, "Example", "1. Example"));
        }
        store.save(new Skill("written", "Example", "1. Example"), SkillCreator.AGENT);
        store.setPinned("pinned", true);
        for (String name : List.of("forgotten", "used", "pinned", "written")) {
            Files.setLastModifiedTime(tempDir.resolve(name).resolve("SKILL.md"),
                    FileTime.from(Instant.now().minus(Duration.ofDays(14).plusMinutes(1))));
        }
        store.recordUse("used");

        assertEquals(1, store.expireProposals(14));

        assertEquals(List.of("pinned", "used", "written", "young"),
                store.inventory().stream().map(SkillInfo::name).toList());
    }

    @Test
    void theSweepLeavesAProposalAlone() {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        store.learn(new Skill("post-digest", "Post a digest", "1. Post it"));

        assertEquals(0, store.sweepLifecycle(30, 90));
        assertEquals(0, store.sweepLifecycle(0, 0));

        assertEquals(SkillState.PROPOSED, info(store, "post-digest").state());
    }

    @Test
    void anEditKeepsTheCreatorAndAnInstallDoesNot() throws IOException {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        writeSkill(tempDir, "by-hand", "Written by hand");
        assertEquals(SkillCreator.UNKNOWN, info(store, "by-hand").creator());
        store.save(new Skill("by-hand", "Edited", "1. Edited"), SkillCreator.AGENT);
        assertEquals(SkillCreator.UNKNOWN, info(store, "by-hand").creator());

        store.save(new Skill("own", "Own", "1. Own"), SkillCreator.AGENT);
        store.save(new Skill("own", "From a registry", "1. Other"), SkillCreator.INSTALLED);
        store.save(new Skill("own", "Edited", "1. Edited"), SkillCreator.AGENT);
        assertEquals(SkillCreator.INSTALLED, info(store, "own").creator());
    }

    private static SkillInfo info(MarkdownSkillStore store, String name) {
        return store.inventory().stream().filter(skill -> skill.name().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void get_unknownSkill_returnsEmpty() {
        assertTrue(storeWithRoots(tempDir).get("nope").isEmpty());
    }

    @Test
    void delete_removesSkill() {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        store.save(new Skill("temp", "temporary", "body"));

        assertTrue(store.delete("temp"));
        assertTrue(store.get("temp").isEmpty());
        assertFalse(store.delete("temp"));
    }

    @Test
    void reads_handWrittenSkillFile() throws IOException {
        Path dir = Files.createDirectories(tempDir.resolve("web-design"));
        Files.writeString(dir.resolve("SKILL.md"),
                "---\nname: web-design\ndescription: \"Web design guidelines\"\n---\n\n"
                        + "# Web Design\nUse a grid.\n",
                StandardCharsets.UTF_8);

        Skill skill = storeWithRoots(tempDir).get("web-design").orElseThrow();
        assertEquals("Web design guidelines", skill.description());
        assertTrue(skill.body().contains("Use a grid."));
    }

    @Test
    void firstRoot_winsOnNameClash() throws IOException {
        Path owned = Files.createDirectories(tempDir.resolve("owned"));
        Path shared = Files.createDirectories(tempDir.resolve("shared"));
        writeSkill(shared, "dup", "from shared");
        storeWithRoots(owned).save(new Skill("dup", "from owned", "body"));

        Skill resolved = storeWithRoots(owned, shared).get("dup").orElseThrow();
        assertEquals("from owned", resolved.description());
    }

    @Test
    void save_rejectsPathTraversalName() {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        assertThrows(IllegalArgumentException.class,
                () -> store.save(new Skill("../evil", "x", "y")));
    }

    @Test
    void lifecycle_archivesUnusedSkill_excludedFromIndex_butStillLoadable() {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        store.save(new Skill("old-skill", "desc", "body"));
        assertTrue(inIndex(store, "old-skill"));

        int changed = store.sweepLifecycle(0, 0);
        assertEquals(1, changed);
        assertFalse(inIndex(store, "old-skill"), "archived skill is excluded from the index");
        assertTrue(store.get("old-skill").isPresent(), "archived skill is still loadable");
    }

    @Test
    void onlyAUseOrTheOwnerBringsAnArchivedSkillBack() {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        store.save(new Skill("merged-away", "An example", "1. Do it"), SkillCreator.AGENT);
        assertTrue(store.setArchived("merged-away", true));
        assertFalse(inIndex(store, "merged-away"));
        assertTrue(store.get("merged-away").isPresent());

        store.sweepLifecycle(30, 90);
        assertFalse(inIndex(store, "merged-away"), "its file is new, and it still is archived");

        store.recordUse("merged-away");
        assertTrue(inIndex(store, "merged-away"));
        store.setArchived("merged-away", true);
        store.setArchived("merged-away", false);
        assertTrue(inIndex(store, "merged-away"));
    }

    @Test
    void aRestoredSkillIsNotArchivedAgainByTheNextSweep() throws IOException {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        store.save(new Skill("old", "An example", "1. Do it"), SkillCreator.AGENT);
        Files.setLastModifiedTime(tempDir.resolve("old").resolve("SKILL.md"),
                FileTime.from(Instant.now().minus(Duration.ofDays(100))));
        store.sweepLifecycle(30, 90);
        assertFalse(inIndex(store, "old"));

        assertTrue(store.setArchived("old", false));
        store.sweepLifecycle(30, 90);

        assertTrue(inIndex(store, "old"));
    }

    @Test
    void aPinnedAProposedAndAMissingSkillAreNotArchived() {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        store.save(new Skill("pinned", "An example", "1. Do it"), SkillCreator.AGENT);
        store.setPinned("pinned", true);
        store.learn(new Skill("proposed", "An example", "1. Do it"));

        assertFalse(store.setArchived("pinned", true));
        assertFalse(store.setArchived("proposed", true));
        assertFalse(store.setArchived("proposed", false));
        assertFalse(store.setArchived("missing", true));
        assertTrue(inIndex(store, "pinned"));
        assertTrue(store.accept("proposed"));
    }

    @Test
    void lifecycle_recordUse_revivesArchivedSkill() {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        store.save(new Skill("revive-me", "desc", "body"));
        store.sweepLifecycle(0, 0);
        assertFalse(inIndex(store, "revive-me"));

        store.recordUse("revive-me");
        assertTrue(inIndex(store, "revive-me"), "a used skill returns to the index");
    }

    @Test
    void lifecycle_pinnedSkill_isNotArchived() {
        MarkdownSkillStore store = storeWithRoots(tempDir);
        store.save(new Skill("keep-me", "desc", "body"));
        assertTrue(store.setPinned("keep-me", true));

        store.sweepLifecycle(0, 0);
        assertTrue(inIndex(store, "keep-me"), "pinned skill survives the sweep");
    }

    private static boolean inIndex(MarkdownSkillStore store, String name) {
        return store.index().stream().anyMatch(summary -> summary.name().equals(name));
    }

    private void writeSkill(Path root, String name, String description) throws IOException {
        Path dir = Files.createDirectories(root.resolve(name));
        Files.writeString(dir.resolve("SKILL.md"),
                "---\nname: " + name + "\ndescription: \"" + description + "\"\n---\n\nbody\n",
                StandardCharsets.UTF_8);
    }
}
