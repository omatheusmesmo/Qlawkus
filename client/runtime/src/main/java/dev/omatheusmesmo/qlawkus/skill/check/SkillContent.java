package dev.omatheusmesmo.qlawkus.skill.check;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillFrontmatter;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;

/**
 * A skill as it would be written, for {@link SkillCheck}.
 *
 * @param scripts the script files by their path in the {@code scripts} folder
 * @param source where it comes from, as the owner or the model gave it
 */
public record SkillContent(String name, String description, String body, Map<String, byte[]> scripts, String source) {

    public SkillContent {
        description = description == null ? "" : description;
        body = body == null ? "" : body;
        scripts = Map.copyOf(scripts);
        source = source == null ? "" : source;
    }

    /** Each file with the digest of its content, named as {@link SkillStore#installedFiles(String)} does. */
    public Map<String, String> fileDigests() {
        Map<String, String> digests = new HashMap<>();
        digests.put(SkillStore.TEXT, SkillDigests.ofText(new Skill(name, description, body)));
        scripts.forEach((path, content) -> digests.put(SkillStore.SCRIPTS + path, SkillDigests.of(content)));
        return digests;
    }

    /** The same for the same files, wherever they come from. An owner who accepts a skill accepts this. */
    public String digest() {
        Map<String, byte[]> files = new HashMap<>();
        files.put("SKILL.md", SkillFrontmatter.render(new Skill(name, description, body)).getBytes(StandardCharsets.UTF_8));
        scripts.forEach((path, content) -> files.put("scripts/" + path, content));
        return SkillDigests.ofAll(files);
    }
}
