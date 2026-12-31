package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.store.pg.SkillEntity;
import io.quarkus.narayana.jta.QuarkusTransaction;

/** What a skill the agent learned by itself goes through, on a backend with the skill table. */
abstract class SkillProposalContract {

    static final String NAME = "proposal-it";

    abstract SkillStore store();

    /** Makes the skill look untouched for that long. */
    void age(Duration unused) {
        QuarkusTransaction.requiringNew().run(
                () -> SkillEntity.update("updatedAt = ?1 where name = ?2", Instant.now().minus(unused), NAME));
    }

    @AfterEach
    void clean() {
        inTransaction(() -> store().delete(NAME));
    }

    @Test
    void waitsOutsideTheIndexUntilItIsAccepted() {
        learn("1. One");

        SkillInfo waiting = info().orElseThrow();
        assertEquals(SkillState.PROPOSED, waiting.state());
        assertEquals(SkillCreator.LEARNED, waiting.creator());
        assertTrue(waiting.createdAt().isAfter(Instant.now().minusSeconds(60)));
        assertFalse(isInjected());

        learn("1. Two");
        assertEquals(SkillState.PROPOSED, info().orElseThrow().state(), "an improvement is not an answer of the owner");
        assertEquals("1. Two", inTransaction(() -> store().get(NAME)).orElseThrow().body());

        assertTrue(inTransaction(() -> store().accept(NAME)));
        assertTrue(isInjected());
        assertFalse(inTransaction(() -> store().accept(NAME)));
    }

    @Test
    void becomesActiveOnItsSecondUse() {
        learn("1. One");

        use();
        assertFalse(isInjected());

        use();
        assertTrue(isInjected());
        assertEquals(2, info().orElseThrow().uses());
    }

    @Test
    void ofSomeoneElseWaitsForTheOwnerHoweverOftenItIsUsed() {
        inTransaction(() -> store().propose(skill("1. One")));

        for (int use = 0; use < 3; use++) {
            use();
        }
        assertEquals(List.of(SkillState.PROPOSED, SkillCreator.INSTALLED),
                List.of(info().orElseThrow().state(), info().orElseThrow().creator()));
        assertFalse(isInjected());

        assertTrue(inTransaction(() -> store().accept(NAME)));
        assertTrue(isInjected());
    }

    @Test
    void isDeletedOnceNobodyTookItUp() {
        learn("1. One");
        assertEquals(0, sweepAndExpire());

        age(Duration.ofDays(14).plusMinutes(1));
        inTransaction(() -> store().setPinned(NAME, true));
        age(Duration.ofDays(14).plusMinutes(1));
        assertEquals(0, sweepAndExpire(), "a pin keeps it");

        inTransaction(() -> store().setPinned(NAME, false));
        age(Duration.ofDays(14).plusMinutes(1));
        assertEquals(1, sweepAndExpire());
        assertTrue(inTransaction(() -> store().get(NAME)).isEmpty());
    }

    @Test
    void anArchivedSkillComesBackByAUseOrByTheOwner() {
        inTransaction(() -> store().save(skill("1. One"), SkillCreator.AGENT));

        assertTrue(archive(true));
        assertEquals(SkillState.ARCHIVED, info().orElseThrow().state());
        assertFalse(isInjected());
        sweepAndExpire();
        assertFalse(isInjected());
        assertTrue(inTransaction(() -> store().get(NAME)).isPresent());

        use();
        assertTrue(isInjected());

        archive(true);
        QuarkusTransaction.requiringNew().run(() -> SkillEntity.update("lastUsedAt = ?1 where name = ?2",
                Instant.now().minus(Duration.ofDays(100)), NAME));
        assertTrue(archive(false));
        sweepAndExpire();
        assertTrue(isInjected(), "the sweep does not undo what the owner did");
    }

    @Test
    void aPinnedAProposedAndAMissingSkillAreNotArchived() {
        assertFalse(archive(true));
        learn("1. One");
        assertFalse(archive(true));
        assertFalse(archive(false));
        assertEquals(SkillState.PROPOSED, info().orElseThrow().state());

        inTransaction(() -> store().accept(NAME) && store().setPinned(NAME, true));
        assertFalse(archive(true));
        assertTrue(isInjected());
    }

    private boolean archive(boolean archived) {
        return inTransaction(() -> store().setArchived(NAME, archived));
    }

    @Test
    void anEditKeepsTheCreatorAndAnInstallDoesNot() {
        inTransaction(() -> store().save(skill("1. One"), SkillCreator.AGENT));
        learn("1. Two");
        assertEquals(List.of(SkillState.ACTIVE, SkillCreator.AGENT),
                List.of(info().orElseThrow().state(), info().orElseThrow().creator()));

        inTransaction(() -> store().save(skill("1. Other"), SkillCreator.INSTALLED));
        inTransaction(() -> store().save(skill("1. Three"), SkillCreator.AGENT));
        assertEquals(SkillCreator.INSTALLED, info().orElseThrow().creator());
    }

    @Test
    void aRowOfAnEarlierReleaseHasNoKnownCreator() {
        inTransaction(() -> store().save(skill("1. One"), SkillCreator.UNKNOWN));
        QuarkusTransaction.requiringNew().run(() -> SkillEntity.update("creator = null where name = ?1", NAME));

        assertEquals(SkillCreator.UNKNOWN, info().orElseThrow().creator());
        assertTrue(isInjected());
    }

    @Test
    void anEarlierReleaseReadsAnArchivedSkillInTheTable() {
        learn("1. One");

        String stored = QuarkusTransaction.requiringNew().call(() -> SkillEntity.getEntityManager()
                .createNativeQuery("select state from skill where name = ?1", String.class)
                .setParameter(1, NAME).getSingleResult().toString());
        assertEquals("ARCHIVED", stored);
    }

    /** Neither moves a proposal to another state: the first ages the other skills, the second deletes. */
    private int sweepAndExpire() {
        return inTransaction(() -> {
            store().sweepLifecycle(30, 90);
            return store().expireProposals(14);
        });
    }

    private void learn(String steps) {
        inTransaction(() -> store().learn(skill(steps)));
    }

    private void use() {
        QuarkusTransaction.requiringNew().run(() -> store().recordUse(NAME));
    }

    private boolean isInjected() {
        return inTransaction(() -> store().index().stream().anyMatch(skill -> skill.name().equals(NAME)));
    }

    final Optional<SkillInfo> info() {
        return inTransaction(() -> store().inventory().stream().filter(skill -> skill.name().equals(NAME)).findFirst());
    }

    private static Skill skill(String steps) {
        return new Skill(NAME, "An example", steps);
    }

    private static <T> T inTransaction(Supplier<T> work) {
        return QuarkusTransaction.requiringNew().call(work::get);
    }
}
