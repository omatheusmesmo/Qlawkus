package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.skills.FileSystemSkill;
import dev.langchain4j.skills.FileSystemSkillLoader;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillChanges;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillOrigin;
import dev.omatheusmesmo.qlawkus.skill.SkillScripts;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.skill.check.SkillCheck;
import dev.omatheusmesmo.qlawkus.skill.check.SkillContent;
import dev.omatheusmesmo.qlawkus.skill.check.SkillDigests;
import dev.omatheusmesmo.qlawkus.skill.check.SkillFinding;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Skills by name. One whose writer the archive does not know counts as installed from outside, and so do all scripts:
 * the archive cannot say who wrote them, so running one asks the owner.
 */
@ApplicationScoped
class SkillsImport implements ImportPart {

    private static final String SKILL = "/SKILL.md";
    private static final String SCRIPTS = "/scripts/";
    private static final String FROM_ARCHIVE = "an imported archive";

    private final SkillStore skills;
    private final SkillCheck check;
    private final Path directory;

    @Inject
    SkillsImport(SkillStore skills, SkillCheck check, AgentConfig config) {
        this(skills, check, Path.of(config.state().root(), ImportService.DIRECTORY));
    }

    SkillsImport(SkillStore skills, SkillCheck check, Path directory) {
        this.skills = skills;
        this.check = check;
        this.directory = directory;
    }

    @Override
    public String name() {
        return "skills";
    }

    @Override
    public List<ImportItem> plan(ImportEntries entries, ImportMode mode) throws IOException {
        JsonNode index = entries.json("skills.json").orElseGet(JsonMapper.shared()::createObjectNode);
        List<ImportItem> items = new ArrayList<>();
        for (String file : entries.names()) {
            if (file.endsWith(SKILL)) {
                String directory = file.substring(0, file.length() - SKILL.length());
                items.add(item(directory, entries, index.path(directory), mode));
            }
        }
        if (mode == ImportMode.REPLACE) {
            skills.inventory().stream().filter(there -> there.creator() != SkillCreator.BUNDLED).map(SkillInfo::name)
                    .filter(there -> !entries.names().contains(there + SKILL))
                    .forEach(there -> items.add(ImportItem.remove(there, () -> skills.delete(there))));
        }
        return items;
    }

    private ImportItem item(String name, ImportEntries entries, JsonNode known, ImportMode mode) throws IOException {
        Skill skill;
        try {
            skill = parsed(entries.file(name + SKILL).orElseThrow());
        } catch (RuntimeException e) {
            return ImportItem.skip(name, "its SKILL.md cannot be read");
        }
        if (!name.equals(skill.name())) {
            return ImportItem.skip(name, "its SKILL.md has another name");
        }
        SkillCreator creator = creator(known);
        if (creator == SkillCreator.BUNDLED) {
            return ImportItem.skip(name, "it comes with an extension");
        }
        Map<String, byte[]> scripts = scripts(name, entries);
        Optional<Skill> there = skills.get(name);
        if (there.isPresent() && isSame(there.get(), skill) && (mode == ImportMode.ADD || hasScripts(name, scripts))) {
            return ImportItem.unchanged(name);
        }
        if (there.isPresent() && mode == ImportMode.ADD) {
            return ImportItem.skip(name, "there is another skill with this name");
        }
        List<SkillFinding> findings = creator.isTheAgent() ? List.of()
                : check.check(new SkillContent(name, skill.description(), skill.body(), scripts,
                        known.path("origin").path("source").asString("")));
        if (!findings.isEmpty()) {
            return ImportItem.skip(name, "the check found something in it, so install it from its source to decide: "
                    + findings.getFirst().place());
        }
        return ImportItem.add(name, () -> {
            if (there.isPresent()) {
                skills.delete(name);
            }
            save(skill, creator, known, scripts);
        }).noting(changedSinceInstall(skill, scripts, known.path("installedFiles")));
    }

    /**
     * Only a note, since an archive is not signed: who changes a file in it can change the digest too. The skill is the
     * owner's as it was, and what is written now becomes the start of the next comparison.
     */
    private static String changedSinceInstall(Skill skill, Map<String, byte[]> scripts, JsonNode recorded) {
        Map<String, String> installed = new HashMap<>();
        recorded.properties().forEach(file -> installed.put(file.getKey(), file.getValue().asString("")));
        if (installed.isEmpty()) {
            return null;
        }
        Map<String, String> archived = new HashMap<>();
        scripts.forEach((path, content) -> archived.put(SkillStore.SCRIPTS + path, SkillDigests.of(content)));
        if (installed.containsKey(SkillStore.TEXT)) {
            archived.put(SkillStore.TEXT, SkillDigests.ofText(skill));
        }
        SkillChanges changes = SkillChanges.between(installed, archived);
        return changes.isEmpty() ? null : "changed since its install: " + changes.describe();
    }

    /** Whether these are the scripts the skill has, but for the mark that they were installed. */
    private boolean hasScripts(String name, Map<String, byte[]> archived) throws IOException {
        Optional<SkillScripts> there = skills.scriptsOf(name);
        if (there.isEmpty()) {
            return archived.isEmpty();
        }
        Map<String, Path> files = there.get().byPath();
        if (!files.keySet().equals(archived.keySet())) {
            return false;
        }
        for (Map.Entry<String, Path> file : files.entrySet()) {
            if (!Arrays.equals(archived.get(file.getKey()), Files.readAllBytes(file.getValue()))) {
                return false;
            }
        }
        return true;
    }

    /** The scripts first: once the skill is there, the same import again takes it for done. */
    private void save(Skill skill, SkillCreator creator, JsonNode known, Map<String, byte[]> scripts) {
        String name = skill.name();
        if (!scripts.isEmpty()) {
            skills.saveScripts(name, scripts, known.path("origin").path("source").asString(FROM_ARCHIVE));
        }
        Skill marked = new Skill(name, skill.description(), OutsideMarks.onInstalled(skill.body()));
        boolean byTheAgent = creator.isTheAgent();
        if (SkillState.PROPOSED.name().equals(known.path("state").asString(null))) {
            skills.learn(byTheAgent ? skill : marked);
        } else {
            skills.save(byTheAgent ? skill : marked, byTheAgent ? creator : SkillCreator.INSTALLED);
        }
        origin(known.path("origin")).ifPresent(origin -> skills.recordOrigin(name, origin));
        if (known.path("pinned").asBoolean(false)) {
            skills.setPinned(name, true);
        }
    }

    private static boolean isSame(Skill there, Skill archived) {
        return there.description().equals(archived.description()) && (there.body().strip().equals(archived.body().strip())
                || there.body().strip().equals(OutsideMarks.onInstalled(archived.body()).strip()));
    }

    /** Reads it as the store does, from a folder of its own that is gone afterwards. */
    private Skill parsed(byte[] content) throws IOException {
        Path folder = Files.createTempDirectory(Files.createDirectories(directory), "skill");
        Path file = folder.resolve("SKILL.md");
        try {
            Files.write(file, content);
            FileSystemSkill parsed = FileSystemSkillLoader.loadSkill(folder);
            return new Skill(parsed.name(), parsed.description() == null ? "" : parsed.description(), parsed.content());
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(folder);
        }
    }

    private static Map<String, byte[]> scripts(String name, ImportEntries entries) throws IOException {
        Map<String, byte[]> scripts = new LinkedHashMap<>();
        for (String file : entries.names()) {
            if (file.startsWith(name + SCRIPTS)) {
                String script = file.substring(name.length() + SCRIPTS.length());
                if (!SkillScripts.INSTALLED_MARKER.equals(script)) {
                    scripts.put(script, entries.file(file).orElseThrow());
                }
            }
        }
        return scripts;
    }

    private static SkillCreator creator(JsonNode known) {
        try {
            return SkillCreator.valueOf(known.path("creator").asString(SkillCreator.UNKNOWN.name()));
        } catch (IllegalArgumentException fromAnotherRelease) {
            return SkillCreator.UNKNOWN;
        }
    }

    private static Optional<SkillOrigin> origin(JsonNode origin) {
        if (!origin.path("source").isString()) {
            return Optional.empty();
        }
        return Optional.of(new SkillOrigin(origin.path("source").asString(), origin.path("candidate").asString(null),
                installedAt(origin.path("installedAt"))));
    }

    private static long installedAt(JsonNode at) {
        try {
            return Instant.parse(at.asString("")).toEpochMilli();
        } catch (DateTimeException unreadable) {
            return Instant.now().toEpochMilli();
        }
    }
}
