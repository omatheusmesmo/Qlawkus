package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStore;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class ApprovalAdminResourceTest {

    private static final String UNKNOWN = "ffffffffffffffffffffffffffffffff";

    @Inject
    ApprovalService approvals;

    @Inject
    ApprovalStore store;

    @Test
    void everyApprovalEndpointRefusesAnonymousCallers() {
        given().when().get("/api/admin/approvals").then().statusCode(401);
        given().when().get("/api/admin/approvals/" + UNKNOWN).then().statusCode(401);
        given().when().post("/api/admin/approvals/" + UNKNOWN + "/approve").then().statusCode(401);
        given().when().post("/api/admin/approvals/" + UNKNOWN + "/deny").then().statusCode(401);
        given().when().post("/api/admin/approvals/" + UNKNOWN + "/close").then().statusCode(401);
        given().when().post("/api/admin/approvals/" + UNKNOWN + "/rerun").then().statusCode(401);
    }

    @Test
    void listReturnsAnArrayForTheOwner() {
        given()
                .auth().basic("qlawkus", "qlawkus-test")
                .when()
                .get("/api/admin/approvals")
                .then()
                .statusCode(200)
                .body("$", hasSize(greaterThanOrEqualTo(0)));
    }

    @Test
    void aMalformedIdIsRejectedAtTheApiBoundary() {
        given()
                .auth().basic("qlawkus", "qlawkus-test")
                .when()
                .get("/api/admin/approvals/..%2F..%2Fetc")
                .then()
                .statusCode(400);
    }

    @Test
    void anUnknownIdIsNotFound() {
        given()
                .auth().basic("qlawkus", "qlawkus-test")
                .when()
                .post("/api/admin/approvals/" + UNKNOWN + "/approve")
                .then()
                .statusCode(404);
    }

    @Test
    void denyOfAnUnknownIdIsNotFound() {
        given()
                .auth().basic("qlawkus", "qlawkus-test")
                .when()
                .post("/api/admin/approvals/" + UNKNOWN + "/deny")
                .then()
                .statusCode(404);
    }

    @Test
    void closeOfAnUnknownIdIsNotFound() {
        given()
                .auth().basic("qlawkus", "qlawkus-test")
                .when()
                .post("/api/admin/approvals/" + UNKNOWN + "/close")
                .then()
                .statusCode(404);
    }

    @Test
    void rerunOfAnUnknownIdIsNotFound() {
        given()
                .auth().basic("qlawkus", "qlawkus-test")
                .when()
                .post("/api/admin/approvals/" + UNKNOWN + "/rerun")
                .then()
                .statusCode(404);
    }

    @Test
    void approveOfANeedsReviewRequestIsRefusedAndRunsNothing() {
        String id = needsReview("rest-approve-review@example.com");

        given()
                .auth().basic("qlawkus", "qlawkus-test")
                .when()
                .post("/api/admin/approvals/" + id + "/approve")
                .then()
                .statusCode(409);

        assertEquals(ApprovalStatus.NEEDS_REVIEW, approvals.find(id).orElseThrow().status());
    }

    @Test
    void closeEndsANeedsReviewRequestWithoutRunningIt() {
        String id = needsReview("rest-close-review@example.com");

        given()
                .auth().basic("qlawkus", "qlawkus-test")
                .when()
                .post("/api/admin/approvals/" + id + "/close")
                .then()
                .statusCode(204);

        assertEquals(ApprovalStatus.CLOSED, approvals.find(id).orElseThrow().status());
    }

    @Test
    void rerunRunsANeedsReviewRequestOnce() {
        String id = needsReview("rest-rerun-review@example.com");

        given()
                .auth().basic("qlawkus", "qlawkus-test")
                .when()
                .post("/api/admin/approvals/" + id + "/rerun")
                .then()
                .statusCode(204);

        ApprovalStatus status = approvals.find(id).orElseThrow().status();
        assertTrue(status == ApprovalStatus.EXECUTED || status == ApprovalStatus.FAILED
                || status == ApprovalStatus.EXECUTING, status.name());
        given()
                .auth().basic("qlawkus", "qlawkus-test")
                .when()
                .post("/api/admin/approvals/" + id + "/rerun")
                .then()
                .statusCode(409);
    }

    private String needsReview(String recipient) {
        approvals.requestApproval("sendEmail", "{\"to\":\"" + recipient + "\"}", "rest-test",
                new AgentDeliveryContext.Snapshot(null, null, null));
        String id = approvals.list().stream()
                .filter(request -> request.preview().contains(recipient))
                .findFirst()
                .map(ApprovalRequest::id)
                .orElseThrow();
        Instant now = Instant.now();
        store.transition(id, ApprovalStatus.PENDING, request -> request.decide(ApprovalStatus.APPROVED, now, "test")
                .settle(ApprovalStatus.EXECUTING, "running"));
        store.transition(id, ApprovalStatus.EXECUTING,
                request -> request.settle(ApprovalStatus.NEEDS_REVIEW, "interrupted"));
        return id;
    }
}
