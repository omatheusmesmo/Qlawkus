package dev.omatheusmesmo.qlawkus.skill.check;

import java.util.stream.Collectors;

import dev.omatheusmesmo.qlawkus.guard.UntrustedFrame;

/**
 * One thing in a skill the owner should see before it is installed.
 *
 * @param file {@code name}, {@code description}, {@code SKILL.md} or {@code scripts/<path>}
 * @param line the first line of it in that file, from 1; in {@code SKILL.md} counted from the first line of the steps
 * @param excerpt that line, for a person: what cannot be seen is spelled out, and it is never longer than
 *        {@value #MAX_EXCERPT} characters. Someone else wrote it, so it does not go to the model outside a frame.
 */
public record SkillFinding(SkillRisk risk, String file, int line, String excerpt) {

    static final int MAX_EXCERPT = 160;
    private static final int MAX_PLACE = 80;

    public SkillFinding {
        excerpt = shown(excerpt);
    }

    /** The risk and the place, with nothing of the text. A path is written by someone else too, so odd characters go. */
    public String place() {
        String path = file.replaceAll("[^A-Za-z0-9._/-]", "?");
        return risk.description() + " (" + (path.length() > MAX_PLACE ? path.substring(0, MAX_PLACE) : path) + ":" + line + ")";
    }

    private static String shown(String text) {
        String visible = text.codePoints().mapToObj(SkillFinding::shown).collect(Collectors.joining())
                .strip().replaceAll("\\s+", " ");
        String safe = UntrustedFrame.defuse(visible);
        return safe.length() <= MAX_EXCERPT ? safe : safe.substring(0, MAX_EXCERPT - 3) + "...";
    }

    private static String shown(int character) {
        return HiddenCharacters.isHidden(character) ? "<U+%04X>".formatted(character) : Character.toString(character);
    }
}
