package dev.omatheusmesmo.qlawkus.it.console;

import static org.hamcrest.Matchers.containsString;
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

@QuarkusTest
class PermissionsConsoleTest {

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
