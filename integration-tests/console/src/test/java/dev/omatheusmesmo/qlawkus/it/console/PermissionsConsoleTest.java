package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@QuarkusTest
class PermissionsConsoleTest {

    private static final AgentDeliveryContext.Snapshot NO_ORIGIN =
            new AgentDeliveryContext.Snapshot(null, null, null);

    @Inject
    PermissionService permissions;

    @BeforeEach
    void resetRuntimePolicy() {
        permissions.reset(PermissionService.Actor.admin("permissions-console-test"), NO_ORIGIN);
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
                .body(containsString("Group"))
                .body(containsString("hx-post=\"/api/admin/permissions/presets/readonly\""))
                .body(containsString("Why?"))
                .body(containsString("hx-put=\"/api/admin/permissions/cells/shell/read\""))
                .body(containsString("Change history"));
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
        org.junit.jupiter.api.Assertions.assertTrue(permissions.audit().getFirst().actor().contains("qlawkus"));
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
    void navigationLinksThePermissionsPage() {
        ConsoleAuth.session()
                .when().get("/console/approvals")
                .then().statusCode(200)
                .body(containsString("href=\"/console/permissions\""));
    }
}
