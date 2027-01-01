package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URL;
import java.time.Instant;
import java.util.List;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStore;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

/**
 * The owner's approval queue in the console. Renders the pending requests with the same admin endpoints the
 * REST API exposes, behind the same basic credential as every other console page.
 */
@QuarkusTest
class ApprovalsConsoleTest {

    private static final String USER = "qlawkus";
    private static final String PASS = "qlawkus-test";

    @Inject
    ApprovalService approvals;

    @Inject
    ApprovalStore store;

    @TestHTTPResource
    URL base;

    @Test
    void approvalsPage_requiresAuthentication() {
        ConsoleAuth.assertRequiresLogin("/console/approvals");
    }

    @Test
    void approvalsPage_listsAPendingRequestWithApproveAndDenyControls() {
        approvals.requestApproval("sendEmail", "{\"to\":\"console-owner@example.com\"}", "console-test",
                new AgentDeliveryContext.Snapshot(null, null, null));
        String id = approvals.list().stream()
                .filter(request -> request.preview().contains("console-owner@example.com"))
                .findFirst()
                .map(ApprovalRequest::id)
                .orElseThrow();

        ConsoleAuth.session()
                .when().get("/console/approvals")
                .then().statusCode(200)
                .body(containsString("<h1>Approvals</h1>"))
                .body(containsString("console-owner@example.com"))
                .body(containsString("hx-post=\"/api/admin/approvals/" + id + "/approve\""))
                .body(containsString("hx-post=\"/api/admin/approvals/" + id + "/deny\""));
    }

    @Test
    void aPendingToolCallOffersTheActionThatApprovesAndGrantsItsTool() {
        String id = pendingId("grant-owner@example.com");

        ConsoleAuth.session()
                .when().get("/console/approvals")
                .then().statusCode(200)
                .body(containsString("hx-post=\"/api/admin/approvals/" + id + "/approve?grant=true\""))
                .body(containsString("Allow for 1 h"));
    }

    @Test
    void aPermissionProposalOffersNoGrant() {
        String id = approvals.requestOwnerAction("owner-action:permissions", "{\"kind\":\"reset\"}",
                "Permission change: reset every runtime change",
                new AgentDeliveryContext.Snapshot(null, null, null)).orElseThrow();

        ConsoleAuth.session()
                .when().get("/console/approvals")
                .then().statusCode(200)
                .body(containsString("id=\"approval-" + id + "\""))
                .body(not(containsString("/api/admin/approvals/" + id + "/approve?grant=true")));
    }

    @Test
    void aPendingRequestIsDrawnAsTheSameCardTheChannelsShow() {
        String id = pendingId("card-owner@example.com");

        ConsoleAuth.session()
                .when().get("/console/approvals")
                .then().statusCode(200)
                .body(containsString("class=\"msg-card msg-card-needs-you\""))
                .body(containsString("data-card-kind=\"approval\""))
                .body(containsString("Approval needed"))
                .body(containsString("Request " + id))
                .body(containsString("hx-post=\"/api/admin/approvals/" + id + "/approve\""));
    }

    @Test
    void aDecidedRequestShowsItsSettledCardWithoutTheDecisionButtons() {
        String id = pendingId("settled-owner@example.com");
        approvals.deny(id, "console-test");

        ConsoleAuth.session()
                .when().get("/console/approvals")
                .then().statusCode(200)
                .body(containsString("class=\"msg-card msg-card-done\""))
                .body(containsString("Denied, so nothing ran."))
                .body(not(containsString("hx-post=\"/api/admin/approvals/" + id + "/approve\"")));
    }

    @Test
    void markupAndLinksFromAToolReachThePageAsText() {
        approvals.requestApproval("<img src=x onerror=alert(1)> [x](http://e.test)",
                "{\"to\":\"markup-owner@example.com\"}", "console-test",
                new AgentDeliveryContext.Snapshot(null, null, null));

        ConsoleAuth.session()
                .when().get("/console/approvals")
                .then().statusCode(200)
                .body(containsString("&lt;img src=x onerror=alert(1)&gt; [x](http://e.test)"))
                .body(not(containsString("<img src=x")))
                .body(not(containsString("href=\"http://e.test\"")));
    }

    @Test
    void theSummaryTilesCountTheQueueByOutcome() {
        String id = pendingId("tally-owner@example.com");
        approvals.deny(id, "console-test");
        long pending = countOf(ApprovalStatus.PENDING);
        long approved = countOf(ApprovalStatus.APPROVED, ApprovalStatus.EXECUTING, ApprovalStatus.EXECUTED);
        long denied = countOf(ApprovalStatus.DENIED);
        long expired = countOf(ApprovalStatus.EXPIRED);

        ConsoleAuth.session()
                .when().get("/console/approvals")
                .then().statusCode(200)
                .body(containsString("data-tally=\"pending\">" + pending + "</strong>"))
                .body(containsString("data-tally=\"approved\">" + approved + "</strong>"))
                .body(containsString("data-tally=\"denied\">" + denied + "</strong>"))
                .body(containsString("data-tally=\"expired\">" + expired + "</strong>"));
    }

    @Test
    void aPendingRequestNamesItsToolAboveItsPreview() {
        String id = pendingId("named-owner@example.com");

        ConsoleAuth.session()
                .when().get("/console/approvals")
                .then().statusCode(200)
                .body(containsString("id=\"approval-" + id + "\""))
                .body(containsString("<span class=\"mono approval-tool\">sendEmail</span>"))
                .body(containsString("<pre class=\"approval-preview mono\">"));
    }

    @Test
    void aNeedsReviewRequestOffersCloseAndRunAgainAndNotTheOldApproveButton() {
        String id = needsReview("review-owner@example.com");

        ConsoleAuth.session()
                .when().get("/console/approvals")
                .then().statusCode(200)
                .body(containsString("id=\"approval-" + id + "\""))
                .body(containsString("hx-post=\"/api/admin/approvals/" + id + "/close\""))
                .body(containsString("hx-post=\"/api/admin/approvals/" + id + "/rerun\""))
                .body(containsString("data-confirm="))
                .body(containsString("first try may already have had its effect"))
                .body(not(containsString("hx-post=\"/api/admin/approvals/" + id + "/approve\"")))
                .body(not(containsString("hx-post=\"/api/admin/approvals/" + id + "/deny\"")));
    }

    @Test
    void aDecidedRequestIsListedInTheHistoryWithItsStatus() {
        String id = pendingId("history-owner@example.com");
        approvals.deny(id, "console-test");

        ConsoleAuth.session()
                .when().get("/console/approvals")
                .then().statusCode(200)
                .body(containsString("id=\"approval-" + id + "\" data-status=\"DENIED\""));
    }

    private long countOf(ApprovalStatus... statuses) {
        return approvals.list().stream()
                .filter(request -> List.of(statuses).contains(request.status()))
                .count();
    }

    @Test
    void sharedNav_linksTheApprovalsPage() {
        ConsoleAuth.session()
                .when().get("/console/skills")
                .then().statusCode(200)
                .body(containsString("href=\"/console/approvals\""))
                .body(not(containsString("undefined")));
    }

    @Test
    void aCrossSiteDecisionFromAnotherPageIsRefusedAndDecidesNothing() {
        String id = pendingId("cross-site-owner@example.com");

        given().auth().preemptive().basic(USER, PASS)
                .header("Origin", "https://evil.example")
                .header("Sec-Fetch-Site", "cross-site")
                .when().post("/api/admin/approvals/" + id + "/approve")
                .then().statusCode(403);

        assertEquals(ApprovalStatus.PENDING, approvals.find(id).orElseThrow().status());
    }

    @Test
    void theConsolesOwnHtmxDecisionIsAccepted() {
        String id = pendingId("htmx-owner@example.com");

        given().auth().preemptive().basic(USER, PASS)
                .header("Origin", base.getProtocol() + "://" + base.getAuthority())
                .header("Sec-Fetch-Site", "same-origin")
                .header("HX-Request", "true")
                .when().post("/api/admin/approvals/" + id + "/deny")
                .then().statusCode(204);

        assertEquals(ApprovalStatus.DENIED, approvals.find(id).orElseThrow().status());
    }

    @Test
    void aScriptWithNoOriginIsAccepted() {
        String id = pendingId("script-owner@example.com");

        given().auth().preemptive().basic(USER, PASS)
                .when().post("/api/admin/approvals/" + id + "/deny")
                .then().statusCode(204);

        assertEquals(ApprovalStatus.DENIED, approvals.find(id).orElseThrow().status());
    }

    private String pendingId(String recipient) {
        approvals.requestApproval("sendEmail", "{\"to\":\"" + recipient + "\"}", "console-test",
                new AgentDeliveryContext.Snapshot(null, null, null));
        return approvals.list().stream()
                .filter(request -> request.preview().contains(recipient))
                .findFirst()
                .map(ApprovalRequest::id)
                .orElseThrow();
    }

    private String needsReview(String recipient) {
        String id = pendingId(recipient);
        Instant now = Instant.now();
        store.transition(id, ApprovalStatus.PENDING, request -> request.decide(ApprovalStatus.APPROVED, now, "test")
                .settle(ApprovalStatus.EXECUTING, "running"));
        store.transition(id, ApprovalStatus.EXECUTING,
                request -> request.settle(ApprovalStatus.NEEDS_REVIEW, "interrupted"));
        return id;
    }
}
