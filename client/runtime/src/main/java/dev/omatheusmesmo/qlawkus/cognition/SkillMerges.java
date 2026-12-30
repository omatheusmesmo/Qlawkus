package dev.omatheusmesmo.qlawkus.cognition;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedger;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import io.quarkus.logging.Log;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The skills that wait to be replaced by a proposed one, and the pairs that need no question any more. A skill is
 * archived only once the one that replaces it was accepted, and only while it still has the text the model read. It is
 * bookkeeping of the curation job, so it lives in one file under the state root whatever the backend is. A file that
 * cannot be read counts as empty: the job then asks again, and archives nothing.
 */
@ApplicationScoped
public class SkillMerges {

    static final String FILE_NAME = "skill-merges.json";
    static final Duration DECLINED_FOR = Duration.ofDays(30);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** A skill as the model read it. */
    public record Original(String name, String hash) {

        static Original of(Skill skill) {
            return new Original(skill.name(), hashOf(skill));
        }
    }

    private enum Status {
        OPEN,
        APPLIED,
        DECLINED
    }

    /** One answer of the model. {@code createdAt} tells the proposal from a later skill with the same name. */
    private record Merge(String merged, Instant createdAt, List<Original> originals, Status status, Instant at) {

        Merge now(Status next, Instant when) {
            return new Merge(merged, createdAt, originals, next, when);
        }

        boolean holds(String name) {
            return originals.stream().anyMatch(original -> original.name().equals(name));
        }
    }

    /** Two texts the model found different, in the order of their hashes. */
    private record Pair(String one, String other) {

        static Pair of(String hash, String another) {
            return hash.compareTo(another) <= 0 ? new Pair(hash, another) : new Pair(another, hash);
        }
    }

    private final Path file;
    private final Clock clock;
    private final List<Merge> merges = new ArrayList<>();
    private final Set<Pair> different = new LinkedHashSet<>();

    @Inject
    public SkillMerges(AgentConfig agent) {
        this(Path.of(agent.state().root(), FILE_NAME), Clock.systemUTC());
    }

    SkillMerges(Path file, Clock clock) {
        this.file = file;
        this.clock = clock;
        load();
    }

    static String hashOf(Skill skill) {
        return TaskLedger.hash(skill.description() + "\n" + skill.body().strip());
    }

    /** Remembers that the proposal {@code merged} replaces {@code originals} once it is accepted. */
    synchronized void propose(String merged, Instant createdAt, List<Original> originals) {
        merges.add(new Merge(merged, createdAt, List.copyOf(originals), Status.OPEN, clock.instant()));
        save();
    }

    /** Remembers that these are not merged for a while, because what the model wrote for them cannot be kept. */
    synchronized void decline(String merged, List<Original> originals) {
        merges.add(new Merge(merged, null, List.copyOf(originals), Status.DECLINED, clock.instant()));
        save();
    }

    synchronized void answeredDifferent(String hash, String another) {
        if (different.add(Pair.of(hash, another))) {
            save();
        }
    }

    /**
     * Whether nobody has to ask about these two: they were found different, or a merge of both was turned down and
     * {@link #settle} has not forgotten it yet.
     */
    synchronized boolean isSettled(String hash, String another) {
        return different.contains(Pair.of(hash, another)) || merges.stream()
                .filter(merge -> merge.status() == Status.DECLINED)
                .map(merge -> merge.originals().stream().map(Original::hash).toList())
                .anyMatch(hashes -> hashes.contains(hash) && hashes.contains(another));
    }

    /** Whether a proposal that waits would replace this skill. */
    synchronized boolean isOpen(String original) {
        return merges.stream().anyMatch(merge -> merge.status() == Status.OPEN && merge.holds(original));
    }

    /** Whether the skill was written to replace others, and not learned from a turn. */
    synchronized boolean isMerge(SkillInfo skill) {
        return merges.stream().anyMatch(merge -> isTheOne(merge, skill));
    }

    /** The skills that are archived when the proposal {@code merged} is accepted. */
    public synchronized List<String> replacedBy(String merged) {
        return merges.stream().filter(merge -> merge.status() == Status.OPEN && merge.merged().equals(merged))
                .flatMap(merge -> merge.originals().stream()).map(Original::name).toList();
    }

    /** The accepted skill {@code original} was archived for. */
    public synchronized Optional<String> replacementOf(String original) {
        return merges.stream().filter(merge -> merge.status() == Status.APPLIED && merge.holds(original))
                .map(Merge::merged).reduce((earlier, later) -> later);
    }

    /** Remembers that the owner wants {@code original} next to the skill that had replaced it. */
    synchronized void keepApart(String original, SkillStore skills) {
        Optional<Skill> replacement = replacementOf(original).flatMap(skills::get);
        merges.replaceAll(merge -> merge.status() == Status.APPLIED && merge.holds(original)
                ? new Merge(merge.merged(), merge.createdAt(),
                        merge.originals().stream().filter(known -> !known.name().equals(original)).toList(), merge.status(),
                        merge.at())
                : merge);
        replacement.ifPresent(
                other -> skills.get(original).ifPresent(skill -> different.add(Pair.of(hashOf(skill), hashOf(other)))));
        save();
    }

    /**
     * Archives what the accepted proposals replace, takes a proposal that is gone for a no, and forgets what no longer
     * matters. Running it again changes nothing.
     *
     * @return how many skills were archived
     */
    synchronized int settle(SkillStore skills) {
        Map<String, SkillInfo> known = skills.inventory().stream()
                .collect(Collectors.toMap(SkillInfo::name, Function.identity(), (first, _) -> first));
        int archived = 0;
        List<Merge> settled = new ArrayList<>();
        for (Merge merge : merges) {
            if (merge.status() != Status.OPEN) {
                settled.add(merge);
                continue;
            }
            SkillInfo merged = known.get(merge.merged());
            if (merged == null || !isTheOne(merge, merged) || merged.state() == SkillState.ARCHIVED) {
                settled.add(merge.now(Status.DECLINED, clock.instant()));
            } else if (merged.state() == SkillState.PROPOSED) {
                settled.add(merge);
            } else {
                archived += archive(merge.originals(), known, skills);
                settled.add(merge.now(Status.APPLIED, clock.instant()));
            }
        }
        Instant since = clock.instant().minus(DECLINED_FOR);
        settled.removeIf(merge -> merge.status() == Status.DECLINED && !merge.at().isAfter(since)
                || merge.status() == Status.APPLIED && !known.containsKey(merge.merged()));
        Set<String> hashes = known.values().stream().filter(skill -> skill.creator() != SkillCreator.BUNDLED)
                .map(skill -> skills.get(skill.name())).flatMap(Optional::stream).map(SkillMerges::hashOf)
                .collect(Collectors.toSet());
        boolean forgot = different.removeIf(pair -> !hashes.contains(pair.one()) || !hashes.contains(pair.other()));
        if (forgot || !settled.equals(merges)) {
            merges.clear();
            merges.addAll(settled);
            save();
        }
        return archived;
    }

    private static int archive(List<Original> originals, Map<String, SkillInfo> known, SkillStore skills) {
        int archived = 0;
        for (Original original : originals) {
            SkillInfo skill = known.get(original.name());
            if (skill != null && skill.state().isInjected() && isTheAgentsToMerge(skill)
                    && skills.get(original.name()).map(SkillMerges::hashOf).filter(original.hash()::equals).isPresent()
                    && skills.setArchived(original.name(), true)) {
                archived++;
            }
        }
        return archived;
    }

    /** Whether the agent wrote the skill and the owner did not pin it. */
    static boolean isTheAgentsToMerge(SkillInfo skill) {
        return !skill.pinned() && skill.creator().isTheAgent();
    }

    private static boolean isTheOne(Merge merge, SkillInfo skill) {
        return merge.merged().equals(skill.name()) && merge.createdAt() != null
                && merge.createdAt().equals(skill.createdAt());
    }

    private void save() {
        ObjectNode root = JSON.createObjectNode();
        ArrayNode written = root.putArray("merges");
        for (Merge merge : merges) {
            ObjectNode node = written.addObject().put("merged", merge.merged()).put("status", merge.status().name())
                    .put("at", merge.at().toString());
            if (merge.createdAt() != null) {
                node.put("createdAt", merge.createdAt().toString());
            }
            ArrayNode originals = node.putArray("originals");
            merge.originals().forEach(
                    original -> originals.addObject().put("name", original.name()).put("hash", original.hash()));
        }
        ArrayNode pairs = root.putArray("different");
        different.forEach(pair -> pairs.addArray().add(pair.one()).add(pair.other()));
        Path temp = file.resolveSibling(FILE_NAME + ".tmp");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(temp, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root));
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write the skill merges at " + file, e);
        }
    }

    private void load() {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            JsonNode root = JSON.readTree(Files.readString(file));
            root.path("merges").forEach(node -> merges.add(new Merge(node.path("merged").stringValue(),
                    node.has("createdAt") ? Instant.parse(node.path("createdAt").stringValue()) : null,
                    node.path("originals").valueStream()
                            .map(original -> new Original(original.path("name").stringValue(),
                                    original.path("hash").stringValue()))
                            .toList(),
                    Status.valueOf(node.path("status").stringValue()), Instant.parse(node.path("at").stringValue()))));
            root.path("different")
                    .forEach(pair -> different.add(Pair.of(pair.path(0).stringValue(), pair.path(1).stringValue())));
        } catch (IOException | RuntimeException e) {
            Log.warnf("The skill merges at %s cannot be read (%s), so skills that look alike are compared again", file,
                    e.getClass().getSimpleName());
            merges.clear();
            different.clear();
        }
    }
}
