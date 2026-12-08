package dev.omatheusmesmo.qlawkus.specialists;

import java.util.Locale;
import java.util.Set;

import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;

/**
 * The most a crew worker may be offered, from the least to the most. Send and delete are in none of them:
 * a worker is never granted either outright, and the approval floor makes any that reaches it wait for the
 * owner.
 */
public enum CrewAccess {

    READ(Set.of(AccessClass.READ)),
    WRITE(Set.of(AccessClass.READ, AccessClass.CREATE, AccessClass.UPDATE)),
    EXECUTE(Set.of(AccessClass.READ, AccessClass.CREATE, AccessClass.UPDATE, AccessClass.EXECUTE));

    private final Set<AccessClass> classes;

    CrewAccess(Set<AccessClass> classes) {
        this.classes = classes;
    }

    boolean covers(AccessClass accessClass) {
        return classes.contains(accessClass);
    }

    /** Reads the word the orchestrator gave. Nothing means {@link #READ}; an unknown word is refused. */
    static CrewAccess parse(String word) {
        if (word == null || word.isBlank()) {
            return READ;
        }
        try {
            return valueOf(word.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw SpecialistProblem.invalid("The access of a task must be read, write or execute.");
        }
    }

    String word() {
        return name().toLowerCase(Locale.ROOT);
    }
}
