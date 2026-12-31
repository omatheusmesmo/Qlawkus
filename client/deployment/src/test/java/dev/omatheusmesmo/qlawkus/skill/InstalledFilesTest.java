package dev.omatheusmesmo.qlawkus.skill;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Answers;

import dev.omatheusmesmo.qlawkus.config.SkillsConfig;

/** What is known of the files of a skill that came from outside, and when they stop being the ones that were installed. */
class InstalledFilesTest {

    private static final Optional<SkillChanges> INTACT = Optional.of(new SkillChanges(List.of(), List.of(), List.of()));
    private static final Optional<SkillChanges> NOT_RECORDED = Optional.empty();

    @TempDir
    Path root;

    private MarkdownSkillStore store;

    @BeforeEach
    void setUp() {
        store = reopened();
        store.save(new Skill("triage", "Triage", "1. Run run.sh\n"), SkillCreator.INSTALLED);
        store.saveScripts("triage", Map.of("run.sh", bytes("echo hi"), "lib/util.sh", bytes("true")), "acme/skills");
    }

    private MarkdownSkillStore reopened() {
        SkillsConfig config = mock(SkillsConfig.class, Answers.RETURNS_DEEP_STUBS);
        when(config.roots()).thenReturn(List.of(root.toString()));
        when(config.proposals().promoteAfterUses()).thenReturn(2);
        return new MarkdownSkillStore(config, new BundledSkills(List.of()));
    }

    @Test
    void aSkillAsItWasInstalledHasNoChangesAlsoAfterItWasUsedPinnedAndReopened() {
        store.recordUse("triage");
        store.setPinned("triage", true);
        store.recordOrigin("triage", new SkillOrigin("acme/skills", null, 1L));

        assertEquals(INTACT, store.changesSinceInstall("triage"));
        assertEquals(INTACT, reopened().changesSinceInstall("triage"));
    }

    @Test
    void everyKindOfChangeIsNamed() throws IOException {
        Files.writeString(scripts().resolve("run.sh"), "echo other");
        Files.delete(scripts().resolve("lib/util.sh"));
        Files.writeString(scripts().resolve("new.sh"), "echo new");
        Files.writeString(root.resolve("triage/SKILL.md"), "---\nname: triage\ndescription: Triage\n---\n1. Other\n");

        assertEquals(Optional.of(new SkillChanges(List.of("scripts/new.sh"), List.of("SKILL.md", "scripts/run.sh"),
                List.of("scripts/lib/util.sh"))), store.changesSinceInstall("triage"));
    }

    @Test
    void whatPythonKeepsBesideAScriptIsNoChange() throws IOException {
        Files.createDirectories(scripts().resolve("lib/__pycache__"));
        Files.writeString(scripts().resolve("lib/__pycache__/util.cpython-314.pyc"), "x");

        assertEquals(INTACT, store.changesSinceInstall("triage"));
    }

    @Test
    void theSpacingOfTheTextIsNoChange() throws IOException {
        Path file = root.resolve("triage/SKILL.md");
        Files.writeString(file, Files.readString(file) + "\n\n");

        assertEquals(INTACT, store.changesSinceInstall("triage"));
    }

    @Test
    void anEditByTheAgentIsNoChangeButItsScriptsAreStillWatched() throws IOException {
        store.save(new Skill("triage", "Triage", "1. Improved"), SkillCreator.AGENT);
        assertEquals(INTACT, store.changesSinceInstall("triage"));

        Files.writeString(scripts().resolve("run.sh"), "echo other");

        assertEquals(List.of("scripts/run.sh"), store.changesSinceInstall("triage").orElseThrow().changed());
    }

    @Test
    void whatTheAgentLearnedIntoItIsNoChangeEither() {
        store.learn(new Skill("triage", "Triage", "1. Learned"));

        assertEquals(INTACT, store.changesSinceInstall("triage"));
    }

    @Test
    void anotherInstallIsTheNewStartingPoint() {
        store.save(new Skill("triage", "Triage", "1. Version two"), SkillCreator.INSTALLED);
        store.saveScripts("triage", Map.of("two.sh", bytes("echo two")), "acme/skills");

        assertEquals(INTACT, store.changesSinceInstall("triage"));
    }

    @Test
    void scriptsWrittenBeforeTheSkillAreKnownToo() throws IOException {
        store.saveScripts("imported", Map.of("a.sh", bytes("echo a")), "an imported archive");
        store.save(new Skill("imported", "Imported", "1. Run a.sh"), SkillCreator.INSTALLED);
        assertEquals(INTACT, store.changesSinceInstall("imported"));

        Files.writeString(root.resolve("imported/scripts/a.sh"), "echo b");

        assertEquals(List.of("scripts/a.sh"), store.changesSinceInstall("imported").orElseThrow().changed());
    }

    @Test
    void aSkillOfTheAgentAndOneFromAnOlderReleaseAreNotRecorded() throws IOException {
        store.save(new Skill("own", "Own", "1. Do it"), SkillCreator.AGENT);
        assertEquals(NOT_RECORDED, store.changesSinceInstall("own"));
        assertEquals(NOT_RECORDED, store.changesSinceInstall("unknown"));

        Files.writeString(root.resolve(".qlawkus-usage.json"), "{\"triage\":{\"state\":\"ACTIVE\",\"creator\":\"INSTALLED\"}}");

        assertEquals(NOT_RECORDED, store.changesSinceInstall("triage"));
    }

    @Test
    void aNewSkillDoesNotInheritWhatWasKnownOfOneRemovedByHand() throws IOException {
        for (String file : List.of("scripts/lib/util.sh", "scripts/lib", "scripts/run.sh", "scripts/.qlawkus-installed",
                "scripts", "SKILL.md")) {
            Files.delete(root.resolve("triage").resolve(file));
        }

        store.save(new Skill("triage", "Mine", "1. Mine"), SkillCreator.AGENT);

        assertEquals(NOT_RECORDED, store.changesSinceInstall("triage"));
    }

    @Test
    void scriptsStayInstalledOnesWhenTheirMarkIsDeleted() throws IOException {
        Files.delete(scripts().resolve(SkillScripts.INSTALLED_MARKER));

        assertTrue(store.scriptsOf("triage").orElseThrow().installed());
    }

    @Test
    void theOwnerCanTakeTheFilesAsTheyAre() throws IOException {
        Files.writeString(scripts().resolve("run.sh"), "echo other");
        Files.writeString(scripts().resolve("new.sh"), "echo new");

        assertTrue(store.acceptFiles("triage"));

        assertEquals(INTACT, store.changesSinceInstall("triage"));
        assertFalse(store.acceptFiles("unknown"));
    }

    @Test
    void usesRecordedAtTheSameTimeDoNotLoseTheFiles() {
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 40; i++) {
                String name = "skill-" + i;
                workers.submit(() -> {
                    store.save(new Skill(name, "One of many", "1. Do it"), SkillCreator.INSTALLED);
                    store.recordUse("triage");
                });
            }
        }

        for (int i = 0; i < 40; i++) {
            assertEquals(INTACT, store.changesSinceInstall("skill-" + i), "skill-" + i);
        }
    }

    private Path scripts() {
        return root.resolve("triage/scripts");
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
