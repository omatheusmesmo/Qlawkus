package dev.omatheusmesmo.qlawkus.cognition;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import dev.omatheusmesmo.qlawkus.skill.Skill;

/** What the model answered when it was asked whether a turn holds a procedure worth keeping. */
sealed interface SkillVerdict {

    /** The turn holds nothing worth keeping, which is the usual answer. */
    record Nothing() implements SkillVerdict {
    }

    /** The turn belongs to the skill called {@code name}, in kebab-case. */
    record Improve(String name) implements SkillVerdict {
    }

    /** No skill covers the procedure. */
    record Create(Skill skill) implements SkillVerdict {
    }

    /** An answer in another shape, or without the reason, the description or the steps of a new skill. */
    record Unreadable() implements SkillVerdict {
    }

    Pattern NONE = Pattern.compile("(?is)NONE\\b.*");
    Pattern NOT_KEBAB = Pattern.compile("[^a-z0-9]+");

    static SkillVerdict of(String response) {
        String answer = response == null ? "" : response.strip();
        if (answer.isEmpty() || NONE.matcher(answer).matches()) {
            return new Nothing();
        }
        SkillText text = SkillText.of(answer);
        return text.header("UPDATE").map(SkillVerdict::kebab).filter(name -> !name.isEmpty())
                .<SkillVerdict> map(Improve::new)
                .or(() -> created(text))
                .orElseGet(Unreadable::new);
    }

    private static Optional<SkillVerdict> created(SkillText text) {
        Optional<String> name = text.header("NEW").map(SkillVerdict::kebab).filter(kebab -> !kebab.isEmpty());
        Optional<String> description = text.header("DESCRIPTION");
        if (name.isEmpty() || description.isEmpty() || text.header("WHY").isEmpty() || text.steps().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Create(new Skill(name.get(), description.get(), text.steps())));
    }

    /** {@code name} as skills are named, so two ways to write the same name are one skill. */
    static String kebab(String name) {
        String joined = NOT_KEBAB.matcher(name.toLowerCase(Locale.ROOT)).replaceAll("-");
        int start = joined.startsWith("-") ? 1 : 0;
        int end = joined.length() - (joined.length() > start && joined.endsWith("-") ? 1 : 0);
        return joined.substring(start, end);
    }
}
