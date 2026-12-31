package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.export.ImportReport.Note;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.skill.check.SkillCheck;
import dev.omatheusmesmo.qlawkus.skill.check.SkillContent;
import dev.omatheusmesmo.qlawkus.skill.check.SkillFinding;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

/**
 * The skills of another agent. Each one waits as a proposal, so that picking it is not yet a yes to its steps, and only the
 * owner makes it active.
 */
@ApplicationScoped
class ForeignSkills {

    static final String SOURCE = "another agent";

    private static final String TEXT = "/SKILL.md";
    private static final String SCRIPTS = "/scripts/";
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
    private static final int MAX_SKILLS = 200;
    private static final int MAX_TEXT_BYTES = 1 << 20;
    private static final int MAX_SCRIPT_BYTES = 5 << 20;

    /**
     * One skill that can come in.
     *
     * @param path the folder it is in
     * @param known whether the agent has it already
     */
    record Found(String id, String path, Skill skill, Map<String, byte[]> scripts, boolean known) {
    }

    /** @param files every file that was read, whether its skill can come in or not */
    record Reading(List<Found> found, List<Note> refused, Set<String> files) {
    }

    private final SkillStore skills;
    private final SkillCheck check;
    private final ArchivedSkills archived;
    private final SecretRedactor redactor;

    @Inject
    ForeignSkills(SkillStore skills, SkillCheck check, ArchivedSkills archived, SecretRedactor redactor) {
        this.skills = skills;
        this.check = check;
        this.archived = archived;
        this.redactor = redactor;
    }

    /** Where one skill is and the scripts beside it, before anything looks into them. */
    private record Folder(String path, Map<String, byte[]> scripts) {

        String text() {
            return path + TEXT;
        }

        int scriptBytes() {
            return scripts.values().stream().mapToInt(script -> script.length).sum();
        }
    }

    Reading read(SafeArchive source, ForeignFiles places) throws IOException {
        Set<String> read = new HashSet<>();
        List<Folder> folders = folders(source, places, read);
        Reading reading = new Reading(new ArrayList<>(), new ArrayList<>(), read);
        Set<String> names = new HashSet<>();
        for (Folder folder : folders) {
            add(folder, source.read(folder.text()).orElseThrow(), names, reading);
        }
        return reading;
    }

    /** Every limit is checked here, since the checks of a skill take longer the more text it has. */
    private static List<Folder> folders(SafeArchive source, ForeignFiles places, Set<String> read) throws IOException {
        List<String> texts = source.names().stream().filter(places::isSkill).toList();
        if (texts.size() > MAX_SKILLS) {
            throw new ImportRefusedException("The archive has " + texts.size() + " skills and at most " + MAX_SKILLS
                    + " can be shown. Send fewer files.");
        }
        List<Folder> folders = new ArrayList<>();
        int budget = MAX_SCRIPT_BYTES;
        for (String text : texts) {
            String path = text.substring(0, text.length() - TEXT.length());
            Map<String, byte[]> scripts = new TreeMap<>();
            for (String file : source.names()) {
                if (file.startsWith(path + SCRIPTS) && !places.isCredentials(file)) {
                    scripts.put(file.substring(path.length() + SCRIPTS.length()), source.read(file).orElseThrow());
                    read.add(file);
                }
            }
            read.add(text);
            Folder folder = new Folder(path, scripts);
            budget -= folder.scriptBytes();
            if (budget < 0) {
                throw new ImportRefusedException("The scripts of the skills are larger than 5 MB. Send fewer files.");
            }
            folders.add(folder);
        }
        return folders;
    }

    private void add(Folder folder, byte[] text, Set<String> names, Reading reading) throws IOException {
        Skill skill;
        try {
            skill = text.length > MAX_TEXT_BYTES ? null : archived.read(text);
        } catch (RuntimeException broken) {
            skill = null;
        }
        if (skill == null) {
            reading.refused().add(new Note(folder.path(), "its SKILL.md cannot be read"));
            return;
        }
        SkillContent content = new SkillContent(skill.name(), skill.description(), skill.body(), folder.scripts(), SOURCE);
        Optional<Skill> there = skills.get(skill.name());
        boolean known = there.isPresent() && ArchivedSkills.isSame(there.get(), skill);
        String problem = problem(content, there.isPresent() && !known, names);
        if (problem == null) {
            String id = FactChunker.factId(folder.path() + "\n" + content.digest());
            reading.found().add(new Found(id, folder.path(), skill, folder.scripts(), known));
        } else {
            reading.refused().add(new Note(folder.path(), problem));
        }
    }

    /** Why the skill cannot come in, or {@code null}. */
    private String problem(SkillContent skill, boolean taken, Set<String> names) {
        if (skill.name() == null || !NAME.matcher(skill.name()).matches()) {
            return "its name cannot be the name of a folder";
        }
        if (!names.add(skill.name())) {
            return "another skill of the archive has its name";
        }
        if (taken) {
            return "there is another skill with this name";
        }
        if (hasSecret(skill.description()) || hasSecret(skill.body()) || skill.scripts().values().stream()
                .anyMatch(script -> hasSecret(new String(script, StandardCharsets.UTF_8)))) {
            return "it looks like it has a secret in it";
        }
        List<SkillFinding> findings = check.check(skill);
        return findings.isEmpty() ? null
                : "the check found something in it, so install it from its source to decide: " + findings.getFirst().place();
    }

    private boolean hasSecret(String text) {
        return !redactor.redact(text).equals(text);
    }

    /**
     * The scripts first: once the skill is there, the same import again takes it for done.
     *
     * @return whether the scripts were kept too
     */
    boolean propose(Found picked) {
        Skill skill = picked.skill();
        boolean kept = picked.scripts().isEmpty() || skills.saveScripts(skill.name(), picked.scripts(), SOURCE);
        skills.propose(new Skill(skill.name(), skill.description(), OutsideMarks.onInstalled(skill.body())));
        return kept;
    }
}
