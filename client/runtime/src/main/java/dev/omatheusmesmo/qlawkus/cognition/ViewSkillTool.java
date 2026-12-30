package dev.omatheusmesmo.qlawkus.cognition;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.guard.UntrustedFrame;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillScripts;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.skill.SkillSummary;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;
import dev.omatheusmesmo.qlawkus.tool.access.ViewOf;
import dev.omatheusmesmo.qlawkus.tool.shell.ConfinedFileRead;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import dev.omatheusmesmo.qlawkus.tool.shell.SkillScriptTool;
import io.quarkus.logging.Log;

/**
 * Loads the full instructions of a skill on demand (progressive disclosure), or the text of one of its scripts. The
 * skills index (name + description) is always in the system prompt; the body is fetched only when the agent
 * decides a skill applies. Looking changes nothing: {@code SkillUses} decides what
 * counts as a use.
 */
@ApplicationScoped
public class ViewSkillTool {

    /** The name that lists every skill, for a library larger than the injected index. */
    static final String ALL = "*";

    /** The longest part of a script that is shown. */
    static final int MAX_SCRIPT_BYTES = 32_000;

    private final SkillStore skillStore;
    private final SecretRedactor redactor;

    @Inject
    public ViewSkillTool(SkillStore skillStore, SecretRedactor redactor) {
        this.skillStore = skillStore;
        this.redactor = redactor;
    }

    @ToolAccess(AccessClass.READ)
    @ViewOf("skill")
    @Tool("""
            Load the full step-by-step instructions of a skill. Call this before you act, when a skill \
            of your Skills section matches the task. With script it shows that script instead.""")
    public String viewSkill(@P("Exact name of the skill") String name,
            @P(value = "Path of one of its scripts, to read it without running it", required = false) String script) {
        if (name == null || name.isBlank()) {
            return "Provide the exact skill name.";
        }
        if (ALL.equals(name.strip())) {
            return skillStore.index().stream().map(SkillSummary::name).sorted().collect(Collectors.joining("\n"));
        }
        Skill skill = skillStore.get(name.strip()).orElse(null);
        if (skill == null || skill.body().isBlank()) {
            return "No skill named '" + name + "' was found. Check the Skills list for exact names.";
        }
        if (script != null && !script.isBlank()) {
            return script(skill.name(), script.strip());
        }
        String steps = isInstalled(skill.name()) ? OutsideMarks.onInstalled(skill.body()) : skill.body();
        return steps + scriptsNote(skill.name());
    }

    /** The scripts are asked too, because their marker stays when the agent rewrites the text and the source is dropped. */
    private boolean isInstalled(String name) {
        return skillStore.originOf(name).isPresent()
                || skillStore.scriptsOf(name).filter(SkillScripts::installed).isPresent();
    }

    private String scriptsNote(String name) {
        Optional<SkillScripts> scripts = skillStore.scriptsOf(name);
        if (scripts.isEmpty()) {
            return "";
        }
        try {
            String names = scripts.get().names();
            if (names.isEmpty()) {
                return "";
            }
            String tool = scripts.get().installed() ? SkillScriptTool.INSTALLED_TOOL : SkillScriptTool.OWN_TOOL;
            return "\n\nScripts shipped with this skill, read with viewSkill and run with " + tool + " (skill = \""
                    + name + "\", script = the path below): " + names;
        } catch (IOException | RuntimeException e) {
            Log.warnf(e, "Failed to list the scripts of skill %s", name);
            return "";
        }
    }

    private String script(String skill, String script) {
        Optional<SkillScripts> scripts = skillStore.scriptsOf(skill);
        if (scripts.isEmpty()) {
            return "The skill '" + skill + "' has no scripts folder.";
        }
        try {
            Path file = scripts.get().resolve(script);
            long size = Files.size(file);
            Optional<String> text = read(file);
            if (text.isEmpty()) {
                return "'" + script + "' is not text (" + size + " bytes), so it cannot be shown.";
            }
            String shown = redactor.redact(text.get());
            String cut = size > MAX_SCRIPT_BYTES
                    ? "Only the first " + MAX_SCRIPT_BYTES + " of " + size
                            + " bytes are shown. Do not run what you have not read."
                    : null;
            if (scripts.get().installed()) {
                return UntrustedFrame.render("skill-script", skill + "/" + script, cut, shown, UntrustedFrame.MAX_CHARS);
            }
            return cut == null ? shown : cut + "\n" + shown;
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        } catch (IOException e) {
            Log.warnf(e, "Failed to read a script of skill %s", skill);
            return "The script '" + script + "' could not be read.";
        }
    }

    /** The beginning of the file, empty when it is not text. */
    private static Optional<String> read(Path file) throws IOException {
        byte[] start;
        boolean whole;
        try (InputStream content = ConfinedFileRead.open(file, () -> {
        })) {
            start = content.readNBytes(MAX_SCRIPT_BYTES);
            whole = content.read() < 0;
        }
        CharBuffer text = CharBuffer.allocate(start.length);
        boolean malformed = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(start), text, whole).isError();
        String decoded = text.flip().toString();
        return malformed || decoded.indexOf('\0') >= 0 ? Optional.empty() : Optional.of(decoded);
    }
}
