package dev.omatheusmesmo.qlawkus.skill;

import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** How the files of a skill differ between two moments. Each file is {@code SKILL.md} or {@code scripts/<path>}, sorted. */
public record SkillChanges(List<String> added, List<String> changed, List<String> removed) {

    private static final int MAX_NAMED = 5;
    private static final int MAX_NAME = 80;

    public SkillChanges {
        added = List.copyOf(added);
        changed = List.copyOf(changed);
        removed = List.copyOf(removed);
    }

    /** Compares two sets of files, each a path with the digest of its content. */
    public static SkillChanges between(Map<String, String> before, Map<String, String> now) {
        return new SkillChanges(sorted(now, file -> !before.containsKey(file)),
                sorted(now, file -> before.containsKey(file) && !before.get(file).equals(now.get(file))),
                sorted(before, file -> !now.containsKey(file)));
    }

    private static List<String> sorted(Map<String, String> files, Predicate<String> wanted) {
        return new TreeSet<>(files.keySet()).stream().filter(wanted).toList();
    }

    /** Whether there is a script that was not there before, by its path or by its content. */
    public boolean bringsScripts() {
        return Stream.concat(added.stream(), changed.stream()).anyMatch(file -> file.startsWith(SkillStore.SCRIPTS));
    }

    public boolean isEmpty() {
        return added.isEmpty() && changed.isEmpty() && removed.isEmpty();
    }

    /** One line that names the files. Someone else may have named them, so odd characters go. */
    public String describe() {
        return Stream.of(named("changed", changed), named("added", added), named("removed", removed))
                .filter(part -> !part.isEmpty()).collect(Collectors.joining("; "));
    }

    private static String named(String kind, List<String> files) {
        if (files.isEmpty()) {
            return "";
        }
        String more = files.size() > MAX_NAMED ? " and " + (files.size() - MAX_NAMED) + " more" : "";
        return kind + " " + files.stream().limit(MAX_NAMED).map(SkillChanges::shown).collect(Collectors.joining(", ")) + more;
    }

    private static String shown(String file) {
        String plain = file.replaceAll("[^A-Za-z0-9._/-]", "?");
        return plain.length() > MAX_NAME ? plain.substring(0, MAX_NAME) : plain;
    }
}
