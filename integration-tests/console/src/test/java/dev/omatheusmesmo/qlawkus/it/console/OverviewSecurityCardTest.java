package dev.omatheusmesmo.qlawkus.it.console;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.ops.security.SecurityReport;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import io.quarkus.test.junit.QuarkusTest;

/** The overview names each risky setting with what to do, and keeps the ones the owner accepted in sight. */
@QuarkusTest
class OverviewSecurityCardTest {

    private static final String CHECK = "sends-or-deletes-not-asked";

    private static final AgentDeliveryContext.Snapshot NOWHERE = new AgentDeliveryContext.Snapshot(null, null, null);

    private static final PermissionService.Actor OWNER = PermissionService.Actor.admin("security-card-test");

    @Inject
    SecurityReport report;

    @Inject
    PermissionService permissions;

    @BeforeEach
    @AfterEach
    void forget() {
        report.withdraw(CHECK, "test");
        permissions.reset(OWNER, NOWHERE);
    }

    @Test
    void theCardIsLoadedOnceSoARefreshNeverTakesTheFormAway() {
        assertThat(get("/console"), containsString("""
                hx-get="/console/overview/security"
                             hx-trigger="load, qk-refresh\""""));
        ConsoleAuth.assertRequiresLogin("/console/overview/security");
    }

    @Test
    void aFindingShowsItsActionAndAnAcceptedOneItsReason() {
        String open = get("/console/overview/security");
        assertThat(open, containsString("data-check=\"" + CHECK + "\" data-acknowledged=\"false\""));
        assertThat(open, containsString("qlawkus.permissions.default.send=ask"));
        assertThat(open, containsString("hx-put=\"/api/admin/security/" + CHECK + "/acknowledgement\""));

        report.acknowledge(CHECK, "<b>a sandbox</b>", "owner");

        String accepted = get("/console/overview/security");
        assertThat(accepted, containsString("data-check=\"" + CHECK + "\" data-acknowledged=\"true\""));
        assertThat(accepted, containsString("&lt;b&gt;a sandbox&lt;/b&gt;"));
        assertThat(accepted, not(containsString("<b>a sandbox")));
    }

    @Test
    void anotherRiskyValueWarnsAgainAndSaysWhatWasAccepted() {
        report.acknowledge(CHECK, "a sandbox", "owner");

        permissions.set("default", "delete", "ask", OWNER, NOWHERE);

        String card = get("/console/overview/security");
        assertThat(card, containsString("data-check=\"" + CHECK + "\" data-acknowledged=\"false\""));
        assertThat(card, containsString("You accepted an earlier value: <span class=\"mono\">send=allow delete=allow</span>"));
    }

    private static String get(String path) {
        return ConsoleAuth.session().get(path).then().statusCode(200).extract().asString();
    }
}
