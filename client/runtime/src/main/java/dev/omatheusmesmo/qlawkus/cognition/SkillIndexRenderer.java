package dev.omatheusmesmo.qlawkus.cognition;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import dev.omatheusmesmo.qlawkus.skill.SkillSummary;

/**
 * Renders the skill index injected into the system prompt every turn: just each skill's name and
 * description (progressive disclosure). The model loads a full body on demand via the
 * {@code viewSkill} tool. Kept separate from {@link SoulEngine} so it can be unit tested without
 * booting the agent.
 */
public final class SkillIndexRenderer {

    private static final Comparator<SkillSummary> MOST_RECENT_FIRST = Comparator
            .comparing(SkillSummary::pinned, Comparator.reverseOrder())
            .thenComparing(SkillSummary::lastActiveAt, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(SkillSummary::name);

    private SkillIndexRenderer() {
    }

    /**
     * @param max the most skills to list; the least recently used are left out and counted
     * @param maxChars the size the list may reach with descriptions. Every listed skill keeps its name, and the
     *        least recently used lose their description first. The order never changes, so a provider can cache it
     */
    public static String render(List<SkillSummary> skills, int max, int maxChars) {
        if (skills == null || skills.isEmpty()) {
            return "";
        }
        List<SkillSummary> listed = skills.stream().sorted(MOST_RECENT_FIRST).limit(Math.max(0, max)).toList();
        Set<String> names = listed.stream().map(SkillSummary::name).collect(Collectors.toSet());
        Set<String> described = described(listed, maxChars);

        StringBuilder sb = new StringBuilder();
        sb.append("## Skills\n\n");
        sb.append("These are reusable procedures you have learned. When a task matches one, call ")
                .append("`viewSkill` with its exact name to load the full instructions before acting. ")
                .append("When you work out a repeatable way to do something, save it with ")
                .append("`createOrUpdateSkill` so you can reuse it later.\n\n");
        for (SkillSummary skill : skills) {
            if (names.contains(skill.name())) {
                sb.append(described.contains(skill.name()) ? line(skill) : nameOnly(skill));
            }
        }
        if (skills.size() > listed.size()) {
            sb.append("\n_(").append(skills.size() - listed.size())
                    .append(" more skills not shown: call `viewSkill` with `").append(ViewSkillTool.ALL)
                    .append("` to list every name.)_\n");
        }
        return sb.toString();
    }

    private static Set<String> described(List<SkillSummary> mostRecentFirst, int maxChars) {
        int size = mostRecentFirst.stream().mapToInt(skill -> nameOnly(skill).length()).sum();
        Set<String> described = new HashSet<>();
        for (SkillSummary skill : mostRecentFirst) {
            size += line(skill).length() - nameOnly(skill).length();
            if (size > maxChars) {
                break;
            }
            described.add(skill.name());
        }
        return described;
    }

    private static String nameOnly(SkillSummary skill) {
        return "- **" + skill.name() + "**\n";
    }

    private static String line(SkillSummary skill) {
        if (skill.description() == null || skill.description().isBlank()) {
            return nameOnly(skill);
        }
        return "- **" + skill.name() + "**: " + skill.description() + "\n";
    }
}
