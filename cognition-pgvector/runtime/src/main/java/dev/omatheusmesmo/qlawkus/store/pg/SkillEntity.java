package dev.omatheusmesmo.qlawkus.store.pg;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillSummary;
import io.quarkus.hibernate.orm.panache.PanacheEntityBase;

/**
 * A skill persisted in Postgres, used by the pgvector and hybrid backends. The skill name is the
 * primary key. Lifecycle telemetry (last use, count, state, pinned) lives in columns here. The
 * static helpers are shared by both backends and must be called from a transactional context.
 */
@Entity
@Table(name = "skill")
public class SkillEntity extends PanacheEntityBase {

    @Id
    public String name;

    @Column(columnDefinition = "TEXT")
    public String description;

    @Column(columnDefinition = "TEXT")
    public String body;

    public Instant lastUsedAt;

    public long useCount;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private SkillState state = SkillState.ACTIVE;

    /**
     * Whether an archived skill is a proposal. It is not a state of its own in the table: a release that does not know it
     * would fail to read the row, and this way it keeps the skill out of the prompt.
     */
    private boolean proposed;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private SkillCreator creator;

    public boolean pinned;

    public Instant createdAt;

    public Instant updatedAt;

    /** Creates or replaces a skill, with the creator and the state it has from now on. */
    public static void write(Skill skill, SkillCreator creator, SkillState state) {
        SkillEntity entity = findById(skill.name());
        boolean isNew = entity == null;
        if (isNew) {
            entity = new SkillEntity();
            entity.name = skill.name();
        }
        entity.description = skill.description() == null ? "" : skill.description();
        entity.body = skill.body() == null ? "" : skill.body();
        entity.creator = creator;
        entity.moveTo(state);
        if (isNew) {
            entity.persist();
        }
    }

    /** Counts a use, which revives the skill. Returns whether that made a proposal active. */
    public static boolean recordUse(String name, int promoteAfterUses) {
        SkillEntity entity = findById(name);
        if (entity == null) {
            return false;
        }
        entity.useCount++;
        entity.lastUsedAt = Instant.now();
        boolean waiting = entity.state() == SkillState.PROPOSED;
        if (waiting && !entity.creator().promotes(entity.useCount, promoteAfterUses)) {
            return false;
        }
        entity.moveTo(SkillState.ACTIVE);
        return waiting;
    }

    public static boolean accept(String name) {
        SkillEntity entity = findById(name);
        if (entity == null || entity.state() != SkillState.PROPOSED) {
            return false;
        }
        entity.moveTo(SkillState.ACTIVE);
        return true;
    }

    /** The proposals nobody used, improved or pinned for {@code days}. */
    public static List<String> expiredProposals(int days) {
        return find("proposed = true and state = ?1 and pinned = false and updatedAt <= ?2", SkillState.ARCHIVED,
                Instant.now().minus(days, ChronoUnit.DAYS)).<SkillEntity> stream().map(skill -> skill.name).toList();
    }

    public SkillState state() {
        return state(state, proposed);
    }

    private static SkillState state(SkillState stored, boolean proposed) {
        return proposed && stored == SkillState.ARCHIVED ? SkillState.PROPOSED : stored;
    }

    private void moveTo(SkillState next) {
        proposed = next == SkillState.PROPOSED;
        state = proposed ? SkillState.ARCHIVED : next;
    }

    public SkillCreator creator() {
        return creator(creator);
    }

    private static SkillCreator creator(SkillCreator stored) {
        return stored == null ? SkillCreator.UNKNOWN : stored;
    }

    public static boolean setPinned(String name, boolean pinned) {
        SkillEntity entity = findById(name);
        if (entity == null) {
            return false;
        }
        entity.pinned = pinned;
        return true;
    }

    /** Puts an archived skill back as if it had just been used, so the next sweep does not archive it again. */
    public static boolean setArchived(String name, boolean archived) {
        SkillEntity entity = findById(name);
        if (entity == null || entity.state() == SkillState.PROPOSED || archived && entity.pinned) {
            return false;
        }
        if (archived) {
            entity.moveTo(SkillState.ARCHIVED);
        } else if (entity.state() == SkillState.ARCHIVED) {
            entity.moveTo(SkillState.ACTIVE);
            entity.lastUsedAt = Instant.now();
        }
        return true;
    }

    public static int sweep(int staleAfterDays, int archiveAfterDays) {
        Instant now = Instant.now();
        long archived = update(
                "state = ?1 where pinned = false and state <> ?1 and coalesce(lastUsedAt, createdAt) < ?2",
                SkillState.ARCHIVED, now.minus(archiveAfterDays, ChronoUnit.DAYS));
        long staled = update(
                "state = ?1 where pinned = false and state = ?2 and coalesce(lastUsedAt, createdAt) < ?3",
                SkillState.STALE, SkillState.ACTIVE, now.minus(staleAfterDays, ChronoUnit.DAYS));
        return (int) (archived + staled);
    }

    /** How each skill was used, by name, read without their bodies and descriptions. */
    public static Map<String, Activity> activity() {
        return getEntityManager()
                .createQuery("select name, state, coalesce(lastUsedAt, createdAt), pinned from SkillEntity", Object[].class)
                .getResultStream()
                .collect(Collectors.toMap(row -> (String) row[0],
                        row -> new Activity(row[1] == SkillState.ARCHIVED, (Instant) row[2], (boolean) row[3])));
    }

    /** Every skill with its state, read without the bodies. */
    public static List<SkillInfo> inventory() {
        return getEntityManager()
                .createQuery("select name, description, state, proposed, creator, createdAt, "
                        + "coalesce(lastUsedAt, createdAt), useCount, pinned from SkillEntity order by name", Object[].class)
                .getResultStream()
                .map(row -> new SkillInfo((String) row[0], (String) row[1], state((SkillState) row[2], (boolean) row[3]),
                        creator((SkillCreator) row[4]), (Instant) row[5], (Instant) row[6], (long) row[7], (boolean) row[8]))
                .toList();
    }

    /** What the index needs to know about the use of a skill. */
    public record Activity(boolean archived, Instant lastActiveAt, boolean pinned) {
    }

    public SkillSummary summary() {
        return new SkillSummary(name, description, lastUsedAt == null ? createdAt : lastUsedAt, pinned);
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = Instant.now();
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
