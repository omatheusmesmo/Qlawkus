package dev.omatheusmesmo.qlawkus.skill.check;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillFrontmatter;

/** Digests of the files of a skill, to tell whether two skills with one name are the same. */
public final class SkillDigests {

    private static final String PREFIX = "sha256:";

    private SkillDigests() {
    }

    public static String of(byte[] content) {
        try {
            return PREFIX + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the JVM specification", e);
        }
    }

    /** Of what a skill says and not of its file, so that spacing makes no difference. */
    public static String ofText(Skill skill) {
        return of(SkillFrontmatter.render(skill).getBytes(StandardCharsets.UTF_8));
    }

    /** One digest for all files, by path and content. The order they come in does not matter. */
    static String ofAll(Map<String, byte[]> files) {
        return of(new TreeMap<>(files).entrySet().stream()
                .map(file -> of(file.getValue()) + " " + file.getKey().length() + " " + file.getKey())
                .collect(Collectors.joining("\n")).getBytes(StandardCharsets.UTF_8));
    }
}
