package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;

/** The client alone, with its own defaults: nothing asks before a send or a delete, so that is a finding. */
@QuarkusTest
class SecurityAdminResourceTest {

    private static final String BASE = "/api/admin/security";
    private static final String CHECK = "sends-or-deletes-not-asked";
    private static final String FOUND = "find { it.id == '" + CHECK + "' }";

    @BeforeEach
    void nothingIsAcknowledged() {
        owner().when().delete(path(CHECK));
    }

    @Test
    void everyEndpointRefusesAnonymousCallers() {
        given().when().get(BASE).then().statusCode(401);
        given().contentType(ContentType.JSON).body("{\"reason\":\"x\"}").when().put(path(CHECK)).then().statusCode(401);
        given().contentType(ContentType.URLENC).formParam("reason", "x").when().put(path(CHECK)).then().statusCode(401);
        given().when().delete(path(CHECK)).then().statusCode(401);
    }

    @Test
    void theOwnerAcknowledgesAFindingAndTakesItBack() {
        owner().when().get(BASE).then().statusCode(200)
                .body(FOUND + ".state", equalTo("send=allow delete=allow"))
                .body(FOUND + ".level", equalTo("MEDIUM"))
                .body(FOUND + ".action", containsString("qlawkus.permissions.default.send=ask"))
                .body(FOUND + ".acknowledged", equalTo(false))
                .body(FOUND + ".acknowledgement", nullValue());

        owner().contentType(ContentType.JSON).body("{\"reason\":\"A sandbox\"}").when().put(path(CHECK)).then()
                .statusCode(200).body("acknowledged", equalTo(true));
        owner().when().get(BASE).then().body(FOUND + ".acknowledgement.reason", equalTo("A sandbox"))
                .body(FOUND + ".acknowledgement.by", equalTo("admin-api:qlawkus"));

        owner().when().delete(path(CHECK)).then().statusCode(204);
        owner().when().delete(path(CHECK)).then().statusCode(404);
        owner().contentType(ContentType.URLENC).formParam("reason", "From the console").when().put(path(CHECK)).then()
                .statusCode(200).body("acknowledgement.reason", equalTo("From the console"));
        owner().when().delete(path(CHECK)).then().statusCode(204);
    }

    @Test
    void whatCannotBeAcknowledgedIsRefusedWithAReason() {
        owner().contentType(ContentType.JSON).body("{}").when().put(path(CHECK)).then().statusCode(400)
                .body("error", containsString("reason"));
        owner().contentType(ContentType.JSON).body("{\"reason\":\"x\"}").when().put(path("nonesuch")).then()
                .statusCode(404);
        owner().contentType(ContentType.JSON).body("{\"reason\":\"x\"}").when().put(path("canary-off")).then()
                .statusCode(409);
    }

    private static String path(String check) {
        return BASE + "/" + check + "/acknowledgement";
    }

    private static RequestSpecification owner() {
        return given().auth().basic("qlawkus", "qlawkus-test");
    }
}
