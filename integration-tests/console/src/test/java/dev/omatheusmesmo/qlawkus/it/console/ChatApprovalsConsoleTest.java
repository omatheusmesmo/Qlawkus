package dev.omatheusmesmo.qlawkus.it.console;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

import java.time.Instant;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStore;
import io.quarkus.test.junit.QuarkusTest;

/**
 * The approvals a conversation is waiting on, drawn inside that conversation's chat page as the same card the
 * channels show. The fragment lists only the requests raised in the session it is asked about.
 */
@QuarkusTest
class ChatApprovalsConsoleTest {

    @Inject
    ApprovalService approvals;

    @Inject
    ApprovalStore store;

    private String pending(String tool, String argument, String session) {
        approvals.requestApproval(tool, "{\"to\":\"" + argument + "\"}", session,
                new AgentDeliveryContext.Snapshot(null, null, null));
        return approvals.list().stream()
                .filter(request -> request.preview().contains(argument))
                .findFirst()
                .map(ApprovalRequest::id)
                .orElseThrow();
    }

    @Test
    void theFragmentRequiresAuthentication() {
        ConsoleAuth.assertRequiresLogin("/console/approvals/chat?sessionId=any");
    }

    @Test
    void aPendingRequestOfTheSessionIsDrawnAsACardWithItsDecisionButtons() {
        String id = pending("sendEmail", "chat-card-owner@example.com", "chat-session-a");

        ConsoleAuth.session()
                .when().get("/console/approvals/chat?sessionId=chat-session-a")
                .then().statusCode(200)
                .body(containsString("class=\"msg-card msg-card-needs-you\""))
                .body(containsString("data-card-kind=\"approval\""))
                .body(containsString("Request " + id))
                .body(containsString("hx-post=\"/api/admin/approvals/" + id + "/approve\""))
                .body(containsString("hx-post=\"/api/admin/approvals/" + id + "/deny\""));
    }

    @Test
    void anInterruptedRequestOfTheSessionOffersCloseAndRunAgainInPlaceOfTheDecision() {
        String id = pending("sendEmail", "chat-review-owner@example.com", "chat-session-review");
        Instant now = Instant.now();
        store.transition(id, ApprovalStatus.PENDING, request -> request.decide(ApprovalStatus.APPROVED, now, "test")
                .settle(ApprovalStatus.NEEDS_REVIEW, "interrupted"));

        ConsoleAuth.session()
                .when().get("/console/approvals/chat?sessionId=chat-session-review")
                .then().statusCode(200)
                .body(containsString("hx-post=\"/api/admin/approvals/" + id + "/close\""))
                .body(containsString("hx-post=\"/api/admin/approvals/" + id + "/rerun\""))
                .body(containsString("first try may already have had its effect"))
                .body(not(containsString("/approve\"")))
                .body(not(containsString("/deny\"")));
    }

    @Test
    void aRequestOfAnotherSessionIsNotShown() {
        String other = pending("sendEmail", "chat-other-owner@example.com", "chat-session-b");

        ConsoleAuth.session()
                .when().get("/console/approvals/chat?sessionId=chat-session-c")
                .then().statusCode(200)
                .body(not(containsString(other)))
                .body(not(containsString("msg-card")));
    }

    @Test
    void aDecidedRequestLeavesTheFragment() {
        String id = pending("sendEmail", "chat-decided-owner@example.com", "chat-session-d");
        approvals.deny(id, "console-test");

        ConsoleAuth.session()
                .when().get("/console/approvals/chat?sessionId=chat-session-d")
                .then().statusCode(200)
                .body(not(containsString(id)));
    }

    @Test
    void markupFromAToolReachesTheFragmentAsText() {
        approvals.requestApproval("<img src=x onerror=alert(1)> [x](http://e.test)",
                "{\"to\":\"chat-markup-owner@example.com\"}", "chat-session-e",
                new AgentDeliveryContext.Snapshot(null, null, null));

        ConsoleAuth.session()
                .when().get("/console/approvals/chat?sessionId=chat-session-e")
                .then().statusCode(200)
                .body(containsString("&lt;img src=x onerror=alert(1)&gt;"))
                .body(not(containsString("<img src=x")))
                .body(not(containsString("href=\"http://e.test\"")));
    }

    @Test
    void theChatPageLoadsAndPollsTheFragmentForItsOwnSession() {
        ConsoleAuth.session()
                .when().get("/console/chat")
                .then().statusCode(200)
                .body(containsString("id=\"chat-approvals\""))
                .body(containsString("hx-get=\"/console/approvals/chat?sessionId="))
                .body(containsString(
                        "hx-trigger=\"load, every 3s [document.visibilityState=='visible'&&!document.querySelector('dialog[open]')]\""));
    }
}
