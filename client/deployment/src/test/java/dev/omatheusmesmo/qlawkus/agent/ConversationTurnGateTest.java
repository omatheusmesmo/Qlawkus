package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate.Permit;
import io.smallrye.mutiny.subscription.Cancellable;

@Timeout(10)
class ConversationTurnGateTest {

    private final ConversationTurnGate gate = new ConversationTurnGate();

    @Test
    void anIdleConversationIsTakenAtOnce() {
        Permit permit = gate.acquire("a").await().indefinitely();

        assertFalse(permit.queued());
        assertTrue(gate.busy("a"));
        permit.release();
        assertFalse(gate.busy("a"));
    }

    @Test
    void aBusyConversationServesItsWaitersInTheOrderTheyArrived() {
        Permit first = gate.acquire("a").await().indefinitely();
        List<String> served = new CopyOnWriteArrayList<>();
        List<Permit> granted = new CopyOnWriteArrayList<>();
        for (String name : List.of("second", "third", "fourth")) {
            gate.acquire("a").subscribe().with(permit -> {
                served.add(name);
                granted.add(permit);
            });
        }
        assertTrue(served.isEmpty(), "nobody runs while the first turn holds the conversation");

        first.release();
        assertEquals(List.of("second"), served);
        assertTrue(granted.get(0).queued());
        granted.get(0).release();
        granted.get(1).release();
        assertEquals(List.of("second", "third", "fourth"), served);
        granted.get(2).release();
        assertFalse(gate.busy("a"));
    }

    @Test
    void onlyTheSameConversationWaits() {
        Permit one = gate.acquire("a").await().indefinitely();

        Permit other = gate.acquire("b").await().indefinitely();

        assertFalse(other.queued());
        one.release();
        other.release();
    }

    @Test
    void theQueuedCallbackRunsOnlyWhenTheConversationIsBusy() {
        AtomicInteger told = new AtomicInteger();
        Permit idle = gate.acquire("a", told::incrementAndGet).await().indefinitely();
        assertEquals(0, told.get());

        gate.acquire("a", told::incrementAndGet).subscribe().with(Permit::release);

        assertEquals(1, told.get());
        idle.release();
        assertFalse(gate.busy("a"));
    }

    @Test
    void releasingTwiceDoesNotLetTwoTurnsIn() {
        Permit first = gate.acquire("a").await().indefinitely();
        List<Permit> granted = new ArrayList<>();
        gate.acquire("a").subscribe().with(granted::add);
        gate.acquire("a").subscribe().with(granted::add);

        first.release();
        first.release();

        assertEquals(1, granted.size());
        granted.get(0).release();
        assertEquals(2, granted.size());
        granted.get(1).release();
    }

    @Test
    void aWaiterThatGivesUpIsSkippedAndNeverBlocksTheOnesBehindIt() {
        Permit first = gate.acquire("a").await().indefinitely();
        Cancellable gone = gate.acquire("a").subscribe().with(permit -> {
            throw new AssertionError("a cancelled waiter must not be served");
        });
        List<Permit> granted = new ArrayList<>();
        gate.acquire("a").subscribe().with(granted::add);

        gone.cancel();
        first.release();

        assertEquals(1, granted.size());
        granted.get(0).release();
        assertFalse(gate.busy("a"));
    }

    @Test
    void anUnsubscribedAcquireTakesNothing() {
        gate.acquire("a");

        assertFalse(gate.busy("a"));
    }

    @Test
    void exclusivelyReleasesWhenTheWorkFails() {
        try {
            gate.exclusively("a", () -> {
                throw new IllegalStateException("boom");
            });
        } catch (IllegalStateException expected) {
            assertEquals("boom", expected.getMessage());
        }

        assertFalse(gate.busy("a"));
    }

    @Test
    void exclusivelyMakesAThreadWaitForTheTurnAhead() throws Exception {
        Permit first = gate.acquire("a").await().indefinitely();
        CompletableFuture<String> second = new CompletableFuture<>();
        Thread caller = new Thread(() -> {
            try {
                second.complete(gate.exclusively("a", () -> "ran"));
            } catch (RuntimeException e) {
                second.completeExceptionally(e);
            }
        });
        caller.start();

        Thread.sleep(200);
        assertFalse(second.isDone(), "the second caller waits for the first turn: " + second);
        first.release();

        assertEquals("ran", second.get(5, TimeUnit.SECONDS));
        assertFalse(gate.busy("a"));
    }
}
