package dev.omatheusmesmo.qlawkus.tools.skillhub;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Chooses which of a source's skills to install from an owner's selection ({@code all}, or
 * comma-separated folder names) and enforces the per-call cap. Shared by the agent tool and the REST
 * install endpoint, so both refuse the same selections.
 */
final class SkillSelection {

    private SkillSelection() {
    }

    static List<SkillCandidate> select(List<SkillCandidate> found, String skills, String source) {
        if (skills.strip().equalsIgnoreCase("all")) {
            return found;
        }
        List<String> wanted = Arrays.stream(skills.split(","))
                .map(String::strip)
                .filter(s -> !s.isEmpty())
                .map(s -> s.toLowerCase(Locale.ROOT))
                .toList();
        if (wanted.isEmpty()) {
            throw new IllegalArgumentException("Name the skills to install, comma-separated, or pass 'all'.");
        }
        List<SkillCandidate> selected = new ArrayList<>();
        for (String want : wanted) {
            SkillCandidate match = one(found, want, source);
            if (!selected.contains(match)) {
                selected.add(match);
            }
        }
        return selected;
    }

    static SkillCandidate one(List<SkillCandidate> found, String name, String source) {
        return found.stream()
                .filter(candidate -> candidate.name().equalsIgnoreCase(name))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("'" + name + "' is not a skill in '" + source
                        + "'. It holds: " + found.stream().map(SkillCandidate::name).collect(Collectors.joining(", "))
                        + "."));
    }

    /** One the check found something in, under the name it is selected by. */
    record Held(String candidate, SkillHeldException reason) {
    }

    /** What became of each skill of a selection. */
    record Installs(List<String> installed, List<Held> held, List<String> failed) {

        /** Throws when one could not be installed, naming what was, so a partial install is visible to the owner. */
        void requireNoFailure() {
            if (!failed.isEmpty()) {
                throw new IllegalStateException("Installed " + (installed.isEmpty() ? "nothing" : String.join(", ", installed))
                        + "; failed: " + String.join("; ", failed) + (held.isEmpty() ? ""
                                : "; held by the check: "
                                        + held.stream().map(Held::candidate).collect(Collectors.joining(", "))));
            }
        }
    }

    /** Installs every candidate, attempting all of them even after a failure or one that is held. */
    static Installs installAll(SkillHub skillHub, List<SkillCandidate> selected, Set<String> accepted) {
        List<String> installed = new ArrayList<>();
        List<Held> held = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (SkillCandidate candidate : selected) {
            try {
                installed.add(skillHub.installCandidate(candidate, accepted).name());
            } catch (SkillHeldException e) {
                held.add(new Held(candidate.name(), e));
            } catch (RuntimeException e) {
                failed.add(candidate.name() + " (" + e.getMessage() + ")");
            }
        }
        return new Installs(installed, held, failed);
    }

    static void requireWithinCap(int selected, int cap) {
        if (selected > cap) {
            throw new SkillLimitException(selected + " skills selected, but at most " + cap
                    + " are installed per call. Select fewer, or raise qlawkus.skill-hub.max-installs-per-call.");
        }
    }
}
