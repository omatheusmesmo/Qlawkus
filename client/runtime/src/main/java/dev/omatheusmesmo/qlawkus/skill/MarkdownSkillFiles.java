package dev.omatheusmesmo.qlawkus.skill;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import dev.langchain4j.skills.FileSystemSkill;
import dev.langchain4j.skills.FileSystemSkillLoader;
import dev.omatheusmesmo.qlawkus.skill.check.SkillDigests;
import dev.omatheusmesmo.qlawkus.store.markdown.WriteProbe;
import io.quarkus.logging.Log;

/**
 * SKILL.md file operations over an ordered list of roots: each skill is a directory
 * {@code <root>/<name>/SKILL.md}. All roots are read (first occurrence of a name wins); writes go
 * to the first root only (the owned, writable one). Usage telemetry and lifecycle state live in a
 * sidecar {@code .qlawkus-usage.json} in the owned root, keeping the SKILL.md content clean and
 * portable. Reused by {@link MarkdownSkillStore} and the hybrid backend. The sidecar is read and written whole, so every
 * method that changes it holds the lock of this object.
 */
public class MarkdownSkillFiles {

    private static final String SKILL_FILE = "SKILL.md";
    private static final String SCRIPTS_DIR = "scripts";
    private static final String USAGE_FILE = ".qlawkus-usage.json";
    private static final String UNREADABLE = "unreadable";

    private final List<Path> roots;

    public MarkdownSkillFiles(List<Path> roots) {
        this.roots = List.copyOf(roots);
    }

    private record Loaded(Skill skill, Path file) {
    }

    public List<SkillSummary> index() {
        Map<String, SkillUsage> usage = readUsage();
        List<SkillSummary> summaries = new ArrayList<>();
        for (Loaded loaded : loadAll().values()) {
            SkillUsage entry = usage.get(loaded.skill().name());
            if (entry != null && !entry.state().isInjected()) {
                continue;
            }
            SkillUsage known = entry == null ? SkillUsage.initial() : entry;
            summaries.add(new SkillSummary(loaded.skill().name(), loaded.skill().description(), lastActive(loaded, known),
                    known.pinned()));
        }
        return summaries;
    }

    /** Every skill, also the ones the index leaves out. */
    public List<SkillInfo> inventory() {
        Map<String, SkillUsage> usage = readUsage();
        return loadAll().values().stream().map(loaded -> {
            SkillUsage known = usage.getOrDefault(loaded.skill().name(), SkillUsage.initial());
            Instant created = known.createdEpochMs() == 0L ? null : Instant.ofEpochMilli(known.createdEpochMs());
            return new SkillInfo(loaded.skill().name(), loaded.skill().description(), known.state(), known.creator(), created,
                    lastActive(loaded, known), known.useCount(), known.pinned());
        }).toList();
    }

    private static Instant lastActive(Loaded loaded, SkillUsage known) {
        return Instant.ofEpochMilli(
                known.lastUsedEpochMs() > 0 ? known.lastUsedEpochMs() : fileModified(loaded.file(), 0L));
    }

    /** Looks for a skill file in the roots and reads none. */
    public boolean isEmpty() {
        for (Path root : roots) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> dirs = Files.list(root)) {
                if (dirs.anyMatch(dir -> Files.isRegularFile(dir.resolve(SKILL_FILE)))) {
                    return false;
                }
            } catch (IOException e) {
                Log.warnf(e, "Failed to list skills root %s", root);
            }
        }
        return true;
    }

    public Optional<Skill> get(String name) {
        Loaded loaded = loadAll().get(name);
        return loaded == null ? Optional.empty() : Optional.of(loaded.skill());
    }

    public Skill save(Skill skill, SkillCreator creator) {
        return write(skill, SkillUsage.created(creator, SkillState.ACTIVE, System.currentTimeMillis()),
                known -> known.savedBy(creator), creator == SkillCreator.INSTALLED);
    }

    public Skill learn(Skill skill) {
        return write(skill, SkillUsage.created(SkillCreator.LEARNED, SkillState.PROPOSED, System.currentTimeMillis()),
                SkillUsage::improved, false);
    }

    /** Someone else wrote it, so its text is recorded as an installed one. */
    public synchronized Skill propose(Skill skill) {
        if (loadAll().containsKey(skill.name())) {
            throw new IllegalStateException("There is a skill named " + skill.name());
        }
        return write(skill, SkillUsage.created(SkillCreator.INSTALLED, SkillState.PROPOSED, System.currentTimeMillis()),
                UnaryOperator.identity(), true);
    }

    /** What is recorded of a skill that is there. */
    public SkillUsage usageOf(String name) {
        return readUsage().getOrDefault(name, SkillUsage.initial());
    }

    private synchronized Skill write(Skill skill, SkillUsage asNew, UnaryOperator<SkillUsage> asKnown, boolean installed) {
        if (skill.name() == null || skill.name().isBlank()) {
            throw new IllegalArgumentException("Skill name must not be blank");
        }
        String name = sanitize(skill.name());
        Path dir = ownedRoot().resolve(name);
        boolean known = loadAll().containsKey(skill.name());
        try {
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(SKILL_FILE), SkillFrontmatter.render(skill),
                    StandardCharsets.UTF_8);
            Log.infof("Skill saved: %s", skill.name());
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to save skill " + skill.name(), e);
        }
        Map<String, SkillUsage> usage = readUsage();
        SkillUsage before = usage.getOrDefault(skill.name(), SkillUsage.initial());
        SkillUsage after = known ? asKnown.apply(before)
                : Files.isDirectory(dir.resolve(SCRIPTS_DIR)) ? asNew.withFiles(before.files()) : asNew;
        usage.put(skill.name(), installed ? withText(skill.name(), after) : after);
        writeUsage(usage);
        return skill;
    }

    private SkillUsage withText(String name, SkillUsage usage) {
        Map<String, String> files = new HashMap<>(usage.files());
        get(name).ifPresent(saved -> files.put(SkillStore.TEXT, SkillDigests.ofText(saved)));
        return usage.withFiles(files);
    }

    public Map<String, String> installedFiles(String name) {
        return readUsage().getOrDefault(name, SkillUsage.initial()).files();
    }

    public Optional<SkillChanges> changesSinceInstall(String name) {
        Map<String, String> installed = installedFiles(name);
        Loaded loaded = installed.isEmpty() ? null : loadAll().get(name);
        if (loaded == null) {
            return Optional.empty();
        }
        Map<String, String> now = scriptDigests(loaded);
        if (installed.containsKey(SkillStore.TEXT)) {
            now.put(SkillStore.TEXT, SkillDigests.ofText(loaded.skill()));
        }
        return Optional.of(SkillChanges.between(installed, now));
    }

    public synchronized boolean acceptFiles(String name) {
        Loaded loaded = loadAll().get(name);
        if (loaded == null) {
            return false;
        }
        Map<String, String> now = scriptDigests(loaded);
        now.put(SkillStore.TEXT, SkillDigests.ofText(loaded.skill()));
        Map<String, SkillUsage> usage = readUsage();
        usage.put(name, usage.getOrDefault(name, SkillUsage.initial()).withFiles(now));
        writeUsage(usage);
        return true;
    }

    private static Map<String, String> scriptDigests(Loaded loaded) {
        Path dir = loaded.file().getParent().resolve(SCRIPTS_DIR);
        Map<String, String> digests = new HashMap<>();
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            return digests;
        }
        try {
            new SkillScripts(dir, true).byPath()
                    .forEach((path, script) -> digests.put(SkillStore.SCRIPTS + path, digest(script)));
        } catch (IOException | UncheckedIOException e) {
            Log.warnf(e, "Failed to list the scripts of skill %s, so they count as changed", loaded.skill().name());
        }
        return digests;
    }

    private static String digest(Path script) {
        try {
            return SkillDigests.of(Files.readAllBytes(script));
        } catch (IOException e) {
            Log.warnf(e, "Failed to read %s, so it counts as changed", script);
            return UNREADABLE;
        }
    }

    public synchronized void recordOrigin(String name, SkillOrigin origin) {
        if (!loadAll().containsKey(name)) {
            return;
        }
        Map<String, SkillUsage> usage = readUsage();
        SkillUsage current = usage.getOrDefault(name, SkillUsage.initial());
        usage.put(name, current.withOrigin(origin));
        writeUsage(usage);
    }

    public Optional<SkillOrigin> originOf(String name) {
        return Optional.ofNullable(readUsage().get(name)).map(SkillUsage::origin);
    }

    public Optional<SkillScripts> scriptsOf(String name) {
        Loaded loaded = loadAll().get(name);
        if (loaded == null) {
            return Optional.empty();
        }
        Path dir = loaded.file().getParent().resolve(SCRIPTS_DIR);
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        boolean installed = Files.isRegularFile(dir.resolve(SkillScripts.INSTALLED_MARKER), LinkOption.NOFOLLOW_LINKS)
                || readUsage().getOrDefault(name, SkillUsage.initial()).hasInstalledScripts();
        return Optional.of(new SkillScripts(dir, installed));
    }

    public synchronized boolean saveScripts(String name, Map<String, byte[]> scripts, String source) {
        Path scriptsDir = ownedRoot().resolve(sanitize(name)).resolve(SCRIPTS_DIR);
        Map<Path, byte[]> targets = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> script : scripts.entrySet()) {
            targets.put(scriptTarget(scriptsDir, script.getKey()), script.getValue());
        }
        try {
            deleteTree(scriptsDir);
            if (targets.isEmpty()) {
                recordScripts(name, Map.of());
                return true;
            }
            Files.createDirectories(scriptsDir);
            Files.writeString(scriptsDir.resolve(SkillScripts.INSTALLED_MARKER), source + "\n", StandardCharsets.UTF_8);
            for (Map.Entry<Path, byte[]> target : targets.entrySet()) {
                Files.createDirectories(target.getKey().getParent());
                Files.write(target.getKey(), target.getValue());
                makeExecutable(target.getKey());
            }
            recordScripts(name, targets);
            Log.infof("Skill scripts saved: %s (%d files)", name, targets.size());
            return true;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to save scripts of skill " + name, e);
        }
    }

    private void recordScripts(String name, Map<Path, byte[]> targets) {
        Path skillDir = ownedRoot().resolve(sanitize(name));
        Map<String, SkillUsage> usage = readUsage();
        SkillUsage current = usage.getOrDefault(name, SkillUsage.initial());
        Map<String, String> files = new HashMap<>(current.files());
        files.keySet().removeIf(file -> file.startsWith(SkillStore.SCRIPTS));
        targets.forEach((target, content) -> files.put(
                skillDir.relativize(target).toString().replace(File.separatorChar, '/'), SkillDigests.of(content)));
        usage.put(name, current.withFiles(files));
        writeUsage(usage);
    }

    private static Path scriptTarget(Path scriptsDir, String relative) {
        if (relative == null || relative.isBlank() || relative.startsWith("/") || relative.contains("\\")
                || relative.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Invalid script path: " + relative);
        }
        Path target = scriptsDir.resolve(relative).normalize();
        if (!target.startsWith(scriptsDir) || target.equals(scriptsDir)
                || scriptsDir.relativize(target).toString().equals(SkillScripts.INSTALLED_MARKER)) {
            throw new IllegalArgumentException("Invalid script path: " + relative);
        }
        return target;
    }

    private static void makeExecutable(Path file) throws IOException {
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-x---"));
        } catch (UnsupportedOperationException e) {
            Log.debugf("No POSIX permissions on %s", file);
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        Files.walkFileTree(dir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException error) throws IOException {
                Files.delete(directory);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    public synchronized boolean delete(String name) {
        Path dir = ownedRoot().resolve(sanitize(name));
        try {
            boolean removed = Files.deleteIfExists(dir.resolve(SKILL_FILE));
            if (removed) {
                deleteTree(dir.resolve(SCRIPTS_DIR));
            }
            if (removed && Files.isDirectory(dir)) {
                try (Stream<Path> remaining = Files.list(dir)) {
                    if (remaining.findAny().isEmpty()) {
                        Files.deleteIfExists(dir);
                    }
                }
            }
            if (removed) {
                Map<String, SkillUsage> usage = readUsage();
                if (usage.remove(name) != null) {
                    writeUsage(usage);
                }
            }
            return removed;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to delete skill " + name, e);
        }
    }

    public synchronized void recordUse(String name, int promoteAfterUses) {
        if (!loadAll().containsKey(name)) {
            return;
        }
        Map<String, SkillUsage> usage = readUsage();
        SkillUsage current = usage.getOrDefault(name, SkillUsage.initial());
        usage.put(name, current.usedAt(System.currentTimeMillis(), promoteAfterUses));
        writeUsage(usage);
    }

    /** Makes a proposal an active skill. Returns {@code false} when there is no proposal with that name. */
    public synchronized boolean accept(String name) {
        Map<String, SkillUsage> usage = readUsage();
        SkillUsage current = usage.get(name);
        if (current == null || current.state() != SkillState.PROPOSED || !loadAll().containsKey(name)) {
            return false;
        }
        usage.put(name, current.withState(SkillState.ACTIVE));
        writeUsage(usage);
        return true;
    }

    /** Deletes the proposals nobody used, improved or pinned for {@code days}, and returns how many. */
    public synchronized int expireProposals(int days) {
        Map<String, SkillUsage> usage = readUsage();
        Instant limit = Instant.now().minus(Duration.ofDays(days));
        List<String> expired = loadAll().values().stream().filter(loaded -> {
            SkillUsage known = usage.getOrDefault(loaded.skill().name(), SkillUsage.initial());
            Instant touched = Instant.ofEpochMilli(
                    Math.max(known.lastUsedEpochMs(), fileModified(loaded.file(), System.currentTimeMillis())));
            return known.state() == SkillState.PROPOSED && !known.pinned() && !touched.isAfter(limit);
        }).map(loaded -> loaded.skill().name()).toList();
        expired.forEach(this::delete);
        return expired.size();
    }

    public synchronized boolean setPinned(String name, boolean pinned) {
        if (!loadAll().containsKey(name)) {
            return false;
        }
        Map<String, SkillUsage> usage = readUsage();
        SkillUsage current = usage.getOrDefault(name, SkillUsage.initial());
        usage.put(name, current.withPinned(pinned));
        writeUsage(usage);
        return true;
    }

    public synchronized boolean setArchived(String name, boolean archived) {
        Map<String, SkillUsage> usage = readUsage();
        SkillUsage current = usage.getOrDefault(name, SkillUsage.initial());
        if (!loadAll().containsKey(name) || current.state() == SkillState.PROPOSED || archived && current.pinned()) {
            return false;
        }
        usage.put(name, current.withArchived(archived, System.currentTimeMillis()));
        writeUsage(usage);
        return true;
    }

    public synchronized int sweepLifecycle(int staleAfterDays, int archiveAfterDays) {
        Map<String, Loaded> skills = loadAll();
        Map<String, SkillUsage> usage = readUsage();
        long now = System.currentTimeMillis();
        int changed = 0;
        for (Loaded loaded : skills.values()) {
            String name = loaded.skill().name();
            SkillUsage current = usage.getOrDefault(name, SkillUsage.initial());
            if (current.pinned() || !current.state().isInjected()) {
                continue;
            }
            long reference = current.lastUsedEpochMs() > 0
                    ? current.lastUsedEpochMs()
                    : fileModified(loaded.file(), now);
            long ageDays = Duration.ofMillis(Math.max(0, now - reference)).toDays();
            SkillState target = ageDays >= archiveAfterDays ? SkillState.ARCHIVED
                    : ageDays >= staleAfterDays ? SkillState.STALE
                            : SkillState.ACTIVE;
            if (target != current.state() && target != SkillState.ACTIVE) {
                usage.put(name, current.withState(target));
                changed++;
            }
        }
        if (changed > 0) {
            writeUsage(usage);
        }
        return changed;
    }

    private Map<String, Loaded> loadAll() {
        Map<String, Loaded> byName = new LinkedHashMap<>();
        for (Path root : roots) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> dirs = Files.list(root)) {
                dirs.filter(Files::isDirectory).sorted().forEach(dir -> readSkill(dir, byName));
            } catch (IOException e) {
                Log.warnf(e, "Failed to list skills root %s", root);
            }
        }
        return byName;
    }

    private void readSkill(Path dir, Map<String, Loaded> byName) {
        Path file = dir.resolve(SKILL_FILE);
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            FileSystemSkill parsed = FileSystemSkillLoader.loadSkill(dir);
            String name = isBlank(parsed.name()) ? dir.getFileName().toString() : parsed.name();
            String description = parsed.description() == null ? "" : parsed.description();
            byName.putIfAbsent(name, new Loaded(new Skill(name, description, parsed.content()), file));
        } catch (RuntimeException e) {
            Log.warnf(e, "Failed to read skill at %s", file);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private Map<String, SkillUsage> readUsage() {
        if (roots.isEmpty()) {
            return new LinkedHashMap<>();
        }
        Path file = usageFile();
        if (!Files.isRegularFile(file)) {
            return new LinkedHashMap<>();
        }
        try {
            return SkillUsageJson.read(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            Log.warnf(e, "Failed to read skill usage sidecar %s", file);
            return new LinkedHashMap<>();
        }
    }

    private void writeUsage(Map<String, SkillUsage> usage) {
        if (roots.isEmpty()) {
            return;
        }
        try {
            Files.createDirectories(ownedRoot());
            Files.writeString(usageFile(), SkillUsageJson.write(usage), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Log.warnf(e, "Failed to write skill usage sidecar");
        }
    }

    private Path usageFile() {
        return ownedRoot().resolve(USAGE_FILE);
    }

    private Path ownedRoot() {
        if (roots.isEmpty()) {
            throw new IllegalStateException("No skill roots configured (qlawkus.skills.roots)");
        }
        return roots.get(0);
    }

    private static long fileModified(Path file, long fallback) {
        try {
            return Files.getLastModifiedTime(file).toMillis();
        } catch (IOException e) {
            return fallback;
        }
    }

    private static String sanitize(String name) {
        String trimmed = name.strip();
        if (trimmed.isEmpty() || trimmed.contains("/") || trimmed.contains("\\")
                || trimmed.contains("..")) {
            throw new IllegalArgumentException("Invalid skill name: " + name);
        }
        return trimmed;
    }

    public void verifyWritable() {
        WriteProbe.verify(ownedRoot());
    }
}
