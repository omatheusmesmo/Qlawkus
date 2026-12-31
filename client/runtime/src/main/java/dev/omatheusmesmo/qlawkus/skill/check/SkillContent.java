package dev.omatheusmesmo.qlawkus.skill.check;

import java.util.Map;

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
}
