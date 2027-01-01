package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.PermissionOverview;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;

@QuarkusTest
class PermissionsConsoleTest {

    private static final String HOSTS = "/api/admin/command-hosts";
    private static final AgentDeliveryContext.Snapshot NO_ORIGIN = new AgentDeliveryContext.Snapshot(null, null, null);
    private static final PermissionService.Actor OWNER = PermissionService.Actor.admin("permissions-console-test");

    @Inject
    PermissionService permissions;

    @BeforeEach
    void resetRuntimePolicy() {
        permissions.reset(OWNER, NO_ORIGIN);
    }

    @AfterEach
    void leaveTheConfiguredPolicy() {
        permissions.reset(OWNER, NO_ORIGIN);
        permissions.endConversation("console-test");
    }

    @Test
    void pageRequiresAuthentication() {
        ConsoleAuth.assertRequiresLogin("/console/permissions");
    }

    @Test
    void pageRendersTheMatrixPresetControlAndCellExplanation() {
        ConsoleAuth.session()
                .when().get("/console/permissions")
                .then().statusCode(200)
                .body(containsString("<h1>Permissions</h1>"))
                .body(containsString("Operation defaults"))
                .body(containsString(
                        "After the agent reads content from outside, a call that can send data out or leave instructions for later waits for you"))
                .body(containsString("Group"))
                .body(containsString("hx-post=\"/api/admin/permissions/presets/readonly\""))
                .body(containsString("Why?"))
                .body(containsString("hx-put=\"/api/admin/permissions/cells/shell/read\""))
                .body(containsString("Change history"));
    }

    @Test
    void pageOffersResetBehindTheConfirmationDialog() {
        ConsoleAuth.session()
                .when().get("/console/permissions")
                .then().statusCode(200)
                .body(containsString("hx-post=\"/api/admin/permissions/reset\""))
                .body(containsString("data-confirm-action=\"Reset permissions\""));
    }

    @Test
    void theOwnerChangesTheHostsACommandCanReach() {
        given().contentType(ContentType.JSON).body("{\"host\":\"docs.example.com\"}").when().post(HOSTS)
                .then().statusCode(401);
        given().when().delete(HOSTS + "/github.com").then().statusCode(401);
        given().when().get("/api/admin/command-hosts").then().statusCode(401);

        admin().contentType(ContentType.URLENC).formParam("host", "*.example.com:8443").when().post(HOSTS)
                .then().statusCode(200).body("status", equalTo("APPLIED"));
        ConsoleAuth.session().when().get("/console/permissions/live").then().statusCode(200)
                .body(containsString("hx-delete=\"/api/admin/command-hosts/*.example.com:8443\""))
                .body(containsString("added by you"))
                .body(containsString("host *.example.com:8443"))
                .body(containsString("this list does not apply"));

        admin().when().delete(HOSTS + "/*.example.com:8443").then().statusCode(200);
        admin().when().delete(HOSTS + "/*.example.com:8443").then().statusCode(400);
        admin().contentType(ContentType.JSON).body("{\"host\":\"*\"}").when().post(HOSTS)
                .then().statusCode(400).body("error", containsString("not a host"));
        admin().when().get("/api/admin/command-hosts").then().statusCode(200)
                .body("reach", equalTo("ANYWHERE"))
                .body("hosts.host", hasItem("github.com"))
                .body("hosts.source", everyItem(equalTo("configuration")));
        admin().when().get("/api/admin/command-hosts/audit").then().statusCode(200)
                .body("[0].target", equalTo("host *.example.com:8443")).body("[0].after", equalTo("refused"));
    }

    @Test
    void thePageListsATemporaryGrantAndTheOwnerRevokesIt() {
        permissions.grant("listEvents", "console-test", OWNER, "0123456789abcdef0123456789abcdef");
        String id = permissions.grants().getFirst().id();

        ConsoleAuth.session()
                .when().get("/console/permissions/live")
                .then().statusCode(200)
                .body(containsString("Temporary grants"))
                .body(containsString("hx-delete=\"/api/admin/permissions/grants/" + id + "\""))
                .body(containsString("listEvents"));

        admin().when().delete("/api/admin/permissions/grants/" + id).then().statusCode(204);

        assertTrue(permissions.grants().isEmpty());
        admin().when().delete("/api/admin/permissions/grants/" + id).then().statusCode(404);
    }

    private static RequestSpecification admin() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test");
    }

    @Test
    void liveGridRequiresAuthentication() {
        ConsoleAuth.assertRequiresLogin("/console/permissions/live");
    }

    @Test
    void liveGridIsAFragmentThatRefreshesItselfInPlace() {
        ConsoleAuth.session()
                .when().get("/console/permissions/live")
                .then().statusCode(200)
                .body(containsString("id=\"permissions-live\""))
                .body(containsString("hx-get=\"/console/permissions/live\""))
                .body(containsString("Operation matrix"))
                .body(containsString("Change history"))
                .body(not(containsString("<html")));
    }

    @Test
    void gridMarksTheLevelInForceInEachCell() {
        permissions.set("shell", "read", "deny", OWNER, NO_ORIGIN);

        ConsoleAuth.session()
                .when().get("/console/permissions/live")
                .then().statusCode(200)
                .body(containsString("value=\"deny\" aria-pressed=\"true\""));
    }

    @Test
    void cellToggleUpdatesTheLivePolicyAndAuditLog() {
        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("level", "ask")
                .when().put("/api/admin/permissions/cells/default/read")
                .then().statusCode(200)
                .body(containsString("default.read: allow -> ask"));

        assertEquals(PermissionLevel.ASK, permissions.overview().defaults().get(AccessClass.READ).level());
        assertEquals("default.read", permissions.audit().getFirst().target());
        assertEquals("admin-api:qlawkus", permissions.audit().getFirst().actor());
    }

    @Test
    void cellChangeAppearsInTheRefreshedGridAndAuditLog() {
        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("level", "ask")
                .when().put("/api/admin/permissions/cells/default/read")
                .then().statusCode(200);

        ConsoleAuth.session()
                .when().get("/console/permissions/live")
                .then().statusCode(200)
                .body(containsString("<span class=\"mono\">default.read</span>"))
                .body(containsString("admin-api:qlawkus"));
    }

    @Test
    void resetDropsTheRuntimeChangesAndShowsInTheAuditLog() {
        PermissionLevel configured = shellDeleteLevel();
        assertNotEquals(PermissionLevel.DENY, configured);
        permissions.set("shell", "delete", "deny", OWNER, NO_ORIGIN);
        assertEquals(PermissionLevel.DENY, shellDeleteLevel());

        ConsoleAuth.session()
                .when().post("/api/admin/permissions/reset")
                .then().statusCode(200);

        assertEquals(configured, shellDeleteLevel());
        assertEquals("reset", permissions.audit().getFirst().target());
        ConsoleAuth.session()
                .when().get("/console/permissions/live")
                .then().statusCode(200)
                .body(containsString("<span class=\"mono\">reset</span>"));
    }

    @Test
    void presetSelectionReplacesRuntimeOverrides() {
        permissions.set("shell", "delete", "deny", PermissionService.Actor.admin("test"), NO_ORIGIN);

        ConsoleAuth.session()
                .contentType("application/x-www-form-urlencoded")
                .formParam("preset", "readonly")
                .when().post("/api/admin/permissions/presets/readonly")
                .then().statusCode(200)
                .body(containsString("APPLIED"));

        assertEquals(PermissionLevel.ALLOW, permissions.overview().defaults().get(AccessClass.READ).level());
        assertEquals(PermissionLevel.DENY, permissions.overview().defaults().get(AccessClass.CREATE).level());
        assertEquals("readonly", permissions.overview().preset());
    }

    @Test
    void theLivePresetCardsMarkTheOneInForce() {
        permissions.applyPreset("readonly", OWNER, NO_ORIGIN);

        ConsoleAuth.session()
                .when().get("/console/permissions/live")
                .then().statusCode(200)
                .body(containsString("data-preset=\"readonly\" aria-current=\"true\""))
                .body(not(containsString("data-preset=\"trusted\" aria-current=\"true\"")));
    }

    @Test
    void navigationLinksThePermissionsPage() {
        ConsoleAuth.session()
                .when().get("/console/approvals")
                .then().statusCode(200)
                .body(containsString("href=\"/console/permissions\""));
    }

    private PermissionLevel shellDeleteLevel() {
        PermissionOverview overview = permissions.overview();
        assertTrue(overview.groups().stream().anyMatch(group -> group.group().equals("shell")));
        return overview.groups().stream()
                .filter(group -> group.group().equals("shell"))
                .findFirst()
                .orElseThrow()
                .cells()
                .get(AccessClass.DELETE)
                .level();
    }
}
