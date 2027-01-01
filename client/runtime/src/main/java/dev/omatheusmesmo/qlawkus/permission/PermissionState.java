package dev.omatheusmesmo.qlawkus.permission;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;

/**
 * One layer of the policy matrix as plain data: the preset it came from, the operation defaults, the
 * cells of each group, the per-tool exceptions, and the session pairs allowed to message each other.
 * The configuration is one layer and what the owner changes at runtime is another; this record is
 * immutable and every {@code with} method returns the next state with the revision advanced.
 *
 * <p>
 * Changing a single entry drops the preset name, because the state is no longer exactly that
 * preset. Applying a preset replaces the matrix entries while keeping session pair grants.
 *
 * @param preset the preset the state was last set from, or null when it is custom
 * @param defaults the level for an operation in any group
 * @param groups the level for an operation in one group
 * @param tools the level for one tool by name
 * @param revision how many changes this state has seen, for compare-and-set
 * @param sessionPairs pairs of sessions allowed to message each other in both directions
 */
public record PermissionState(String preset, Map<AccessClass, PermissionLevel> defaults,
        Map<String, Map<AccessClass, PermissionLevel>> groups, Map<String, PermissionLevel> tools, long revision,
        Set<SessionPair> sessionPairs) {

    public PermissionState {
        defaults = copyOf(defaults);
        groups = copyGroups(groups);
        tools = Map.copyOf(new TreeMap<>(tools));
        sessionPairs = sessionPairs == null || sessionPairs.isEmpty() ? Set.of() : Set.copyOf(new TreeSet<>(sessionPairs));
    }

    public PermissionState(String preset, Map<AccessClass, PermissionLevel> defaults,
            Map<String, Map<AccessClass, PermissionLevel>> groups, Map<String, PermissionLevel> tools, long revision) {
        this(preset, defaults, groups, tools, revision, Set.of());
    }

    public static PermissionState empty() {
        return new PermissionState(null, Map.of(), Map.of(), Map.of(), 0, Set.of());
    }

    public PermissionState withDefault(AccessClass operation, PermissionLevel level) {
        Map<AccessClass, PermissionLevel> next = new EnumMap<>(AccessClass.class);
        next.putAll(defaults);
        next.put(operation, level);
        return new PermissionState(null, next, groups, tools, revision + 1, sessionPairs);
    }

    public PermissionState withCell(String group, AccessClass operation, PermissionLevel level) {
        Map<String, Map<AccessClass, PermissionLevel>> next = new LinkedHashMap<>(groups);
        Map<AccessClass, PermissionLevel> cells = new EnumMap<>(AccessClass.class);
        cells.putAll(next.getOrDefault(group, Map.of()));
        cells.put(operation, level);
        next.put(group, cells);
        return new PermissionState(null, defaults, next, tools, revision + 1, sessionPairs);
    }

    public PermissionState withTool(String tool, PermissionLevel level) {
        Map<String, PermissionLevel> next = new LinkedHashMap<>(tools);
        next.put(tool, level);
        return new PermissionState(null, defaults, groups, next, revision + 1, sessionPairs);
    }

    /** Replaces the matrix entries with the operation defaults of a preset. */
    public PermissionState withPreset(String name, Map<AccessClass, PermissionLevel> levels) {
        return new PermissionState(name, levels, Map.of(), Map.of(), revision + 1, sessionPairs);
    }

    /** Allows a pair of sessions to message each other in either direction. */
    public PermissionState withSessionPair(SessionPair pair) {
        Set<SessionPair> next = new TreeSet<>(sessionPairs);
        next.add(pair);
        return new PermissionState(preset, defaults, groups, tools, revision + 1, next);
    }

    /** Removes one session pair grant. */
    public PermissionState withoutSessionPair(SessionPair pair) {
        Set<SessionPair> next = new TreeSet<>(sessionPairs);
        next.remove(pair);
        return new PermissionState(preset, defaults, groups, tools, revision + 1, next);
    }

    /** Removes every pair grant involving {@code sessionId}. */
    public PermissionState withoutSessionPairsInvolving(String sessionId) {
        Set<SessionPair> next = new TreeSet<>(sessionPairs);
        next.removeIf(pair -> pair.involves(sessionId));
        return new PermissionState(preset, defaults, groups, tools, revision + 1, next);
    }

    /** The same entries with a fixed revision, for loading a persisted state. */
    public PermissionState atRevision(long next) {
        return new PermissionState(preset, defaults, groups, tools, next, sessionPairs);
    }

    /** Drops every entry; the revision still advances so a pending change that expected the old state is refused. */
    public PermissionState cleared() {
        return new PermissionState(null, Map.of(), Map.of(), Map.of(), revision + 1, Set.of());
    }

    public boolean isEmpty() {
        return defaults.isEmpty() && groups.isEmpty() && tools.isEmpty() && sessionPairs.isEmpty();
    }

    private static Map<AccessClass, PermissionLevel> copyOf(Map<AccessClass, PermissionLevel> source) {
        return source.isEmpty() ? Map.of() : Map.copyOf(new EnumMap<>(source));
    }

    private static Map<String, Map<AccessClass, PermissionLevel>> copyGroups(
            Map<String, Map<AccessClass, PermissionLevel>> source) {
        Map<String, Map<AccessClass, PermissionLevel>> copy = new TreeMap<>();
        source.forEach((group, cells) -> copy.put(group, copyOf(cells)));
        return Map.copyOf(copy);
    }
}
