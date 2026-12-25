package dev.omatheusmesmo.qlawkus.tools.skillhub;

import java.util.Arrays;
import java.util.Objects;

/**
 * One file of a skill's {@code scripts/} folder, before it is installed. {@code path} is relative to that
 * folder. {@code content} is set when the bytes were already read (an archive); otherwise {@code location}
 * is the URL they are fetched from when the skill is installed.
 */
public record SkillScript(String path, String location, byte[] content) {

    @Override
    public boolean equals(Object other) {
        return other instanceof SkillScript(String otherPath, String otherLocation, byte[] otherContent)
                && Objects.equals(path, otherPath)
                && Objects.equals(location, otherLocation)
                && Arrays.equals(content, otherContent);
    }

    @Override
    public int hashCode() {
        return Objects.hash(path, location, Arrays.hashCode(content));
    }

    /** The size only, so a log line never carries the content. */
    @Override
    public String toString() {
        return "SkillScript[path=" + path
                + ", location=" + location
                + ", content=" + (content == null ? 0 : content.length) + " bytes" + "]";
    }
}
