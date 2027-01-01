package dev.omatheusmesmo.qlawkus.it.scenarios;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.dto.SessionMessage;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.OwnerSessions;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.testing.scenario.RequestLog;
import dev.omatheusmesmo.qlawkus.testing.scenario.ScriptedModel;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
@QuarkusTestResource(ScriptedModel.class)
class SessionMessageTurnTest {

    private static final String CODE = "task-code";
    private static final String REVIEW = "task-review";

    @Inject
    AgentRunner agent;

    @Inject
    SessionStore sessions;

    @Inject
    OwnerSessions owner;

    @Inject
    WorkingMemoryStore memory;

    @Inject
    ConversationLifecycle lifecycle;

    @Inject
    ConversationTurnGate gate;

    @Inject
    AgentDeliveryContext delivery;

    @Inject
    ApprovalService approvals;

    @Inject
    PermissionService permissions;

    RequestLog model;

    @BeforeEach
    void twoOpenSessions() {
        model.dropScript();
        model.clear();
        memory.purgeAll();
        waiting().forEach(request -> approvals.deny(request.id(), "test"));
        permissions.closeSession(CODE);
        open(CODE, "Code");
        open(REVIEW, "Review");
    }

    @Test
    @ActivateRequestContext
    void aSessionAsksAnotherOneAndTheAnswerBackWaitsForTheOwner() {
        ConversationTurnGate.Permit reviewIsBusy = gate.acquire(REVIEW).await().indefinitely();
        askReviewFromCode();
        model.clear();
        model.willCall("sendToSession", "{\"session\": \"Code\", \"message\": \"The tests are fine.\"}");
        model.willSay("I asked for your approval.");

        reviewIsBusy.release();
        await().atMost(Duration.ofSeconds(20)).until(() -> shown(REVIEW).size() == 2 && !gate.busy(REVIEW));

        assertEquals(new SessionMessage("session", "- From \"Code\": Look at the tests."), shown(REVIEW).getFirst());
        assertTrue(model.bodies().getFirst().contains("another session of the owner wrote this, not the owner"));
        assertEquals(List.of("sendToSession"), waiting().stream().map(ApprovalRequest::toolName).toList());
        assertEquals(2, shown(CODE).size(), "nothing reaches the first session before the owner agrees");
    }

    @Test
    @ActivateRequestContext
    void aSessionAtWorkReadsTheMessageAfterItsNextToolCall() {
        ConversationTurnGate.Permit reviewIsBusy = gate.acquire(REVIEW).await().indefinitely();
        askReviewFromCode();
        model.clear();
        model.willCall("listFiles", "{\"path\": \".\"}");
        model.willSay("Seen.");

        say(REVIEW, "What is in the workspace?");
        reviewIsBusy.release();
        await().atMost(Duration.ofSeconds(20)).until(() -> !gate.busy(REVIEW));

        assertFalse(model.bodies().getFirst().contains("Look at the tests."));
        assertTrue(model.bodies().get(1).contains("From \\\"Code\\\": Look at the tests."), model.bodies().get(1));
        assertEquals(2, model.bodies().size(), "no turn follows for a message that was read");
    }

    private void askReviewFromCode() {
        model.willCall("sendToSession", "{\"session\": \"Review\", \"message\": \"Look at the tests.\"}");
        model.willSay("I asked the other session.");
        lifecycle.beforeTurn(CODE);
        assertEquals("I asked the other session.", say(CODE, "Ask the review session to look at the tests."));
        ApprovalRequest first = waiting().getFirst();
        assertEquals("sendToSession", first.toolName(), "the first message of a pair waits for the owner");
        approvals.approve(first.id(), "test");
        await().atMost(Duration.ofSeconds(20)).until(() -> permissions.allowsSessionPair(CODE, REVIEW));
    }

    private String say(String session, String text) {
        try (AgentDeliveryContext.Scope ignored = delivery.scoped(session, null, null, false)) {
            return agent.chat(session, text);
        }
    }

    private List<SessionMessage> shown(String session) {
        return owner.messages(session, null, null).messages().stream()
                .map(message -> new SessionMessage(message.role(), message.text())).toList();
    }

    private List<ApprovalRequest> waiting() {
        return approvals.list().stream().filter(request -> request.status() == ApprovalStatus.PENDING).toList();
    }

    private void open(String id, String title) {
        Instant now = Instant.now();
        sessions.save(new Session(id, SessionKind.TASK, SessionStatus.ACTIVE, Lifetime.PERSISTENT, null, title, null, null,
                now, now, now, null, null, List.of()));
    }
}
