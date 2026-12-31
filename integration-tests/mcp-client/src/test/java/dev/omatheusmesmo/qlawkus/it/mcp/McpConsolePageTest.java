package dev.omatheusmesmo.qlawkus.it.mcp;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.specification.RequestSpecification;

/** Exercises the optional console and MCP extensions together, without a live model or MCP server. */
@QuarkusTest
class McpConsolePageTest {
    @Test
    void pageRequiresAuthenticationAndRendersTheInstalledCapability() {
        given().redirects().follow(false).get("/console/mcp").then().statusCode(302)
                .header("Location", endsWith("/console/login"));
        consoleSession().get("/console/mcp")
                .then().statusCode(200).body(containsString("MCP connections"))
                .body(containsString("/console/mcp.js"), containsString("mcp-secret-value"),
                        containsString("type=\"password\""), containsString("Browser sign-in (SSO)"));
        consoleSession().get("/console")
                .then().statusCode(200).body(containsString("href=\"/console/mcp\""));
    }

    @Test
    void catalogIsOwnerOnlyAndDescribesConnectionsWithoutSecretValues() {
        String path = "/api/admin/mcp/connections/catalog";
        given().redirects().follow(false).get(path).then().statusCode(anyOf(is(302), is(401)));
        consoleSession().get(path).then().statusCode(200)
                .body("id", hasItems("ms-learn", "cloudflare-docs", "context7", "github", "playwright", "fixture"))
                .body("find { it.id == 'github' }.credentials[0].name", equalTo("Authorization"))
                .body("find { it.id == 'github' }.credentials[0].value", nullValue());
        consoleSession().get("/console/mcp").then().body(containsString("mcp-catalog"));
        consoleSession().contentType("application/json").body("""
                {"id":"playwright","transport":"STDIO","enabled":true,"command":["changed"]}
                """).post(path).then().statusCode(400).body("error", containsString("catalog"));

    }

    private static RequestSpecification consoleSession() {
        String cookie = given().redirects().follow(false)
                .contentType("application/x-www-form-urlencoded")
                .formParam("username", "qlawkus")
                .formParam("password", "qlawkus-test")
                .when().post("/console/login")
                .then().statusCode(302)
                .extract().cookie("quarkus-credential");
        return given().cookie("quarkus-credential", cookie);
    }

    @Test
    void sameAdminRegistryUsedByUiPersistsDisabledConnections() {
        var auth = given().auth().preemptive().basic("qlawkus", "qlawkus-test");
        auth.contentType("application/json").body("""
                {"id":"console-fixture","transport":"HTTP","enabled":false,
                 "url":"http://127.0.0.1:1/mcp","command":[],"headerSecretRefs":{},"environmentSecretRefs":{}}
                """).put("/api/admin/mcp/connections/console-fixture").then().statusCode(200).body("state",
                equalTo("DISABLED"));
        given().auth().preemptive().basic("qlawkus", "qlawkus-test").get("/api/admin/mcp/connections")
                .then().statusCode(200).body("id", hasItem("console-fixture"));
        given().auth().preemptive().basic("qlawkus", "qlawkus-test").delete("/api/admin/mcp/connections/console-fixture")
                .then().statusCode(204);
    }

    @Test
    void browserAssetUsesSameOriginRequestsAndTextRendering() {
        given().get("/console/mcp.js").then().statusCode(200)
                .body(containsString("credentials: \"same-origin\""), containsString("textContent"),
                        not(containsString("innerHTML")), not(containsString("localStorage")));
    }
}
