package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItems;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class DiagnosticsAdminResourceTest {

    @Test
    void everyCallerNeedsAuthentication() {
        given().when().get("/api/admin/diagnostics").then().statusCode(401);
    }

    @Test
    void theOwnerReadsTheSameLinesAsTheStartupReport() {
        given().auth().basic("qlawkus", "qlawkus-test").when().get("/api/admin/diagnostics").then()
                .statusCode(200)
                .body("subsystem", hasItems("core", "storage", "fixture", "ThrowingFixture"))
                .body("find { it.subsystem == 'fixture' }.severity", equalTo("DEGRADED"))
                .body("find { it.subsystem == 'fixture' }.action", equalTo("Set the fixture datasource."))
                .body("find { it.subsystem == 'ThrowingFixture' }.summary",
                        equalTo("unknown (IllegalStateException)"));
    }
}
