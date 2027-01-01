package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;

import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.specification.RequestSpecification;

/**
 * One list of what waits for the owner, over REST and on the console: a pending approval shows with what can be
 * done about it and leaves when it is decided, its arguments never reach the summary, and an item that waits for a
 * decision cannot be dismissed.
 */
@QuarkusTest
class WaitingConsoleTest {

    @Inject
    ApprovalService approvals;

    @Test
    void theListIsPrivateToTheOwner() {
        given().get("/api/admin/waiting").then().statusCode(401);
        given().delete("/api/admin/waiting/approval:0123456789abcdef0123456789abcdef:0").then().statusCode(401);
        ConsoleAuth.assertRequiresLogin("/console/waiting");
        ConsoleAuth.assertRequiresLogin("/console/overview/waiting");
    }

    @Test
    void aPendingApprovalWaitsWithItsDecisionsAndLeavesWhenItIsDecided() {
        String marker = UUID.randomUUID().toString();
        String id = pending(marker);

        owner().get("/api/admin/waiting").then().statusCode(200)
                .body("items.find { it.id == '" + id + "' }.kind", equalTo("approval"))
                .body("items.find { it.id == '" + id + "' }.dismissible", equalTo(false))
                .body("items.find { it.id == '" + id + "' }.actions[0].path",
                        equalTo("/api/admin/approvals/" + id + "/approve"))
                .body("items.find { it.id == '" + id + "' }.actions[1].path",
                        equalTo("/api/admin/approvals/" + id + "/deny"));

        String page = console().get("/console/waiting").then().statusCode(200).extract().asString();
        assertThat(page, containsString("data-id=\"" + id + "\""));
        assertThat("a call is approved where its arguments are shown", page,
                not(containsString("/api/admin/approvals/" + id + "/approve")));
        assertThat(page, containsString("href=\"/console/approvals#approval-" + id + "\""));
        assertThat(page, containsString("hx-post=\"/api/admin/approvals/" + id + "/deny\""));
        assertThat(page, not(containsString(marker)));

        owner().post("/api/admin/approvals/" + id + "/deny").then().statusCode(204);

        owner().get("/api/admin/waiting").then().statusCode(200)
                .body("items.findAll { it.id == '" + id + "' }.size()", equalTo(0));
    }

    @Test
    void anItemThatWaitsForADecisionCannotBeDismissed() {
        String id = pending(UUID.randomUUID().toString());
        String key = owner().get("/api/admin/waiting").then().statusCode(200)
                .extract().jsonPath().getString("items.find { it.id == '" + id + "' }.key");

        owner().delete("/api/admin/waiting/" + key).then().statusCode(409)
                .body("error", containsString("cannot be dismissed"));

        owner().get("/api/admin/waiting").then().statusCode(200)
                .body("items.findAll { it.id == '" + id + "' }.size()", equalTo(1));

        owner().post("/api/admin/approvals/" + id + "/deny").then().statusCode(204);
    }

    @Test
    void theOverviewCardCountsWhatWaitsAndLinksToTheList() {
        String id = pending(UUID.randomUUID().toString());
        int waiting = owner().get("/api/admin/waiting").then().statusCode(200).extract().jsonPath().getInt("total");

        String card = console().get("/console/overview/waiting").then().statusCode(200).extract().asString();
        assertThat(card, containsString("data-waiting=\"" + waiting + "\""));
        assertThat(card, containsString("href=\"/console/waiting\""));
        assertThat(console().get("/console").then().statusCode(200).extract().asString(),
                containsString("hx-get=\"/console/overview/waiting\""));

        owner().post("/api/admin/approvals/" + id + "/deny").then().statusCode(204);
    }

    /** A pending request for a tool that is not registered, found again by the marker in its arguments. */
    private String pending(String marker) {
        approvals.requestApproval("sendEmail", "{\"to\":\"owner-" + marker + "@example.com\"}", "waiting-test",
                new AgentDeliveryContext.Snapshot(null, null, null));
        return approvals.list().stream()
                .filter(request -> request.status() == ApprovalStatus.PENDING && request.arguments().contains(marker))
                .map(ApprovalRequest::id).findFirst().orElseThrow();
    }

    private static RequestSpecification owner() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test");
    }

    private static RequestSpecification console() {
        return ConsoleAuth.session();
    }
}
