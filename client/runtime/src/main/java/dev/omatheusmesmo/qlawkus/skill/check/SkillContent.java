package dev.omatheusmesmo.qlawkus.skill.check;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillFrontmatter;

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

    /** The same for the same files, wherever they come from. An owner who accepts a skill accepts this. */
    public String digest() {
        Map<String, byte[]> files = new HashMap<>();
        files.put("SKILL.md", SkillFrontmatter.render(new Skill(name, description, body)).getBytes(StandardCharsets.UTF_8));
        scripts.forEach((path, content) -> files.put("scripts/" + path, content));
        return SkillDigests.ofAll(files);
    }
}
