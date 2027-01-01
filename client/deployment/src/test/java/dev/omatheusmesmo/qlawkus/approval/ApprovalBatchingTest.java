package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * Gated calls raised in one turn are offered to the owner together, once the turn is over: one card for two or more,
 * today's card for one, and an immediate card for a call with no open turn.
 */
class ApprovalBatchingTest {

    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot("telegram:42", "telegram",
            "42");

    @TempDir
    Path root;

    private FileApprovalStore store;
    private Recorder notifier;
    private ApprovalService service;

    @BeforeEach
    void setUp() {
        store = new FileApprovalStore(root, 100);
        notifier = new Recorder();
        service = new ApprovalService(store, new Config(), toolName -> Optional.empty(), notifier, text -> text,
                Runnable::run, new AgentDeliveryContext(), new AgentMeters(new SimpleMeterRegistry()),
                Clock.systemUTC(), List.of(), tool -> PermissionLevel.ALLOW);
        service.recover();
    }

    private String hold(String conversation, String recipient) {
        return service.requestApproval("sendEmail", "{\"to\":\"" + recipient + "\"}", conversation, ORIGIN);
    }

    @Test
    void fiveCallsInOneTurnWaitForTheTurnThenArriveAsOneCardWithFiveItems() {
        String conversation = "batch-five";
        AgentTurn turn = AgentTurn.open(conversation, "telegram", false);

        IntStream.range(0, 5).forEach(n -> hold(conversation, "a" + n + "@example.com"));

        assertEquals(5, store.list().size());
        assertTrue(notifier.singles.isEmpty() && notifier.batches.isEmpty(), "nothing is sent while the turn runs");

        turn.close("ok");

        assertTrue(notifier.singles.isEmpty());
        assertEquals(1, notifier.batches.size());
        Recorder.Batch batch = notifier.batches.get(0);
        assertEquals(5, batch.requests().size());
        assertEquals(5, batch.card().fields().size());
        assertEquals("Approve 5 actions?", batch.card().title());
        assertEquals(2, batch.card().actions().size());
        assertEquals(store.list().stream().map(ApprovalRequest::id).collect(Collectors.toSet()),
                batch.requests().stream().map(ApprovalRequest::id).collect(Collectors.toSet()));
    }

    @Test
    void aSingleCallArrivesAfterTheTurnAsExactlyTheCardItAlwaysHad() {
        String conversation = "batch-one";
        AgentTurn turn = AgentTurn.open(conversation, "telegram", false);

        hold(conversation, "a@example.com");
        assertTrue(notifier.singles.isEmpty());
        turn.close("ok");

        assertEquals(1, notifier.singles.size());
        assertTrue(notifier.batches.isEmpty());
        MessageCard card = notifier.singles.get(0);
        assertEquals(2, card.actions().size());
        assertTrue(card.actions().get(0).command().startsWith("/approve "));
        assertEquals(0, card.fields().size());
    }

    @Test
    void aCallWithNoOpenTurnIsOfferedAtOnce() {
        hold("batch-none", "a@example.com");

        assertEquals(1, notifier.singles.size());
    }

    @Test
    void aTurnThatClosesWithAFailureStillSendsWhatItHeld() {
        String conversation = "batch-failed";
        AgentTurn turn = AgentTurn.open(conversation, "telegram", false);
        hold(conversation, "a@example.com");
        hold(conversation, "b@example.com");

        turn.close("error");

        assertEquals(1, notifier.batches.size());
    }

    @Test
    void twoTurnsOnTwoConversationsAreNeverMixed() {
        AgentTurn first = AgentTurn.open("batch-x", "telegram", false);
        AgentTurn second = AgentTurn.open("batch-y", "telegram", false);
        hold("batch-x", "a@example.com");
        hold("batch-y", "b@example.com");

        first.close("ok");
        second.close("ok");

        assertEquals(2, notifier.singles.size());
        assertTrue(notifier.batches.isEmpty());
    }

    @Test
    void moreThanEightHeldCallsSplitIntoGroupsOfAtMostEight() {
        String conversation = "batch-many";
        AgentTurn turn = AgentTurn.open(conversation, "telegram", false);
        IntStream.range(0, 17).forEach(n -> hold(conversation, "a" + n + "@example.com"));

        turn.close("ok");

        assertEquals(List.of(8, 8), notifier.batches.stream().map(batch -> batch.requests().size()).toList());
        assertEquals(1, notifier.singles.size(), "the remaining one keeps today's card");
    }

    @Test
    void theNoticeTheModelGetsSaysTheHeldCallsAreDecidedTogetherAndPromisesNoOrder() {
        String conversation = "batch-notice";
        AgentTurn turn = AgentTurn.open(conversation, "telegram", false);

        String notice = hold(conversation, "a@example.com");
        turn.close("ok");

        assertTrue(notice.contains("together"), notice);
        assertTrue(notice.contains("NOT been executed"), notice);
    }

    private static final class Recorder implements ApprovalNotifier {

        record Batch(List<ApprovalRequest> requests, MessageCard card) {
        }

        final List<MessageCard> singles = new ArrayList<>();
        final List<Batch> batches = new ArrayList<>();

        @Override
        public void notifyOrigin(ApprovalRequest request, String text) {
        }

        @Override
        public void prompt(ApprovalRequest request, MessageCard card) {
            singles.add(card);
        }

        @Override
        public void promptBatch(List<ApprovalRequest> requests, List<MessageCard> cards, MessageCard batchCard,
                String language) {
            batches.add(new Batch(requests, batchCard));
        }

        @Override
        public void decided(ApprovalRequest request) {
        }
    }

    private static final class Config implements ApprovalConfig {

        @Override
        public Optional<List<String>> tools() {
            return Optional.of(List.of("sendEmail"));
        }

        @Override
        public Duration expiry() {
            return Duration.ofHours(24);
        }

        @Override
        public int maxPending() {
            return 50;
        }

        @Override
        public int previewMaxChars() {
            return 200;
        }

        @Override
        public boolean holdUnseenAddresses() {
            return true;
        }

        @Override
        public Duration grantDuration() {
            return Duration.ofHours(1);
        }

        @Override
        public Duration grantMax() {
            return Duration.ofHours(8);
        }
    }
}
