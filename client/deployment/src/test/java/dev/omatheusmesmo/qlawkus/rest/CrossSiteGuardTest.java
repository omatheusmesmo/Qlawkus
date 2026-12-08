package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URL;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.specification.RequestSpecification;

/**
 * A browser holding the owner's cached Basic credentials sends them on a request another site started, so
 * every state-changing call to the console and the admin API must prove it did not come from elsewhere.
 * The proof is the browser's own {@code Sec-Fetch-Site} and {@code Origin} headers; a client that sends
 * neither (curl, a script) is not a browser acting for another site and keeps working.
 */
@QuarkusTest
class CrossSiteGuardTest {

    private static final String EVIL = "https://evil.example";

    @Inject
    ApprovalService approvals;

    @TestHTTPResource
    URL base;

    @Test
    void aCrossSiteDecisionIsRefusedAndDecidesNothing() {
        String id = pendingRequest("cross-site@example.com");

        owner()
                .header("Origin", EVIL)
                .header("Sec-Fetch-Site", "cross-site")
                .when().post("/api/admin/approvals/" + id + "/deny")
                .then().statusCode(403);

        assertEquals(ApprovalStatus.PENDING, approvals.find(id).orElseThrow().status());
    }

    @Test
    void aForeignOriginAloneIsRefusedAndDecidesNothing() {
        String id = pendingRequest("origin-only@example.com");

        owner()
                .header("Origin", EVIL)
                .when().post("/api/admin/approvals/" + id + "/deny")
                .then().statusCode(403);

        assertEquals(ApprovalStatus.PENDING, approvals.find(id).orElseThrow().status());
    }

    @Test
    void aSameSiteButCrossOriginRequestIsRefused() {
        String id = pendingRequest("same-site@example.com");

        owner()
                .header("Sec-Fetch-Site", "same-site")
                .when().post("/api/admin/approvals/" + id + "/deny")
                .then().statusCode(403);

        assertEquals(ApprovalStatus.PENDING, approvals.find(id).orElseThrow().status());
    }

    @Test
    void aSameOriginHtmxRequestIsAccepted() {
        String id = pendingRequest("same-origin@example.com");

        owner()
                .header("Origin", base.getProtocol() + "://" + base.getAuthority())
                .header("Sec-Fetch-Site", "same-origin")
                .header("HX-Request", "true")
                .when().post("/api/admin/approvals/" + id + "/deny")
                .then().statusCode(204);

        assertEquals(ApprovalStatus.DENIED, approvals.find(id).orElseThrow().status());
    }

    @Test
    void aRequestWithoutOriginOrFetchMetadataIsAccepted() {
        String id = pendingRequest("curl@example.com");

        owner()
                .when().post("/api/admin/approvals/" + id + "/deny")
                .then().statusCode(204);

        assertEquals(ApprovalStatus.DENIED, approvals.find(id).orElseThrow().status());
    }

    @Test
    void everyStateChangingMethodOnTheGuardedSurfaceIsRefusedCrossSite() {
        for (String method : new String[] { "POST", "PUT", "PATCH", "DELETE" }) {
            owner()
                    .header("Sec-Fetch-Site", "cross-site")
                    .when().request(method, "/api/admin/scheduled-tasks/none")
                    .then().statusCode(403);
        }
        owner()
                .header("Sec-Fetch-Site", "cross-site")
                .when().post("/console/anything")
                .then().statusCode(403);
        owner()
                .header("Origin", EVIL)
                .contentType("application/json")
                .body("{\"message\":\"hi\"}")
                .when().post("/api/chat/sync")
                .then().statusCode(403);
    }

    @Test
    void readsAreNeverRefused() {
        owner()
                .header("Origin", EVIL)
                .header("Sec-Fetch-Site", "cross-site")
                .when().get("/api/admin/approvals")
                .then().statusCode(200);
    }

    @Test
    void theRefusalCarriesAnErrorMessage() {
        owner()
                .header("Sec-Fetch-Site", "cross-site")
                .when().post("/api/admin/approvals/ffffffffffffffffffffffffffffffff/deny")
                .then().statusCode(403)
                .body("error", containsString("cross-site"));
    }

    private RequestSpecification owner() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test");
    }

    private String pendingRequest(String recipient) {
        approvals.requestApproval("sendEmail", "{\"to\":\"" + recipient + "\"}", "guard-test",
                new AgentDeliveryContext.Snapshot(null, null, null));
        return approvals.list().stream()
                .filter(request -> request.preview().contains(recipient))
                .findFirst()
                .map(ApprovalRequest::id)
                .orElseThrow();
    }
}
