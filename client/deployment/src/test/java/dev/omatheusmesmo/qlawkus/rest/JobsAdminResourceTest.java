package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.notNullValue;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.specification.RequestSpecification;

@QuarkusTest
class JobsAdminResourceTest {

    private static final String BASE = "/api/admin/jobs";

    private static RequestSpecification owner() {
        return given().auth().basic("qlawkus", "qlawkus-test");
    }

    @Test
    void stoppingAJobThatDoesNotExistAnswersNotFoundWithAnError() {
        owner().when().post(BASE + "/no-such-job/stop").then().statusCode(404).body("error", notNullValue());
    }

    @Test
    void theJobEndpointsRefuseAnonymousCallers() {
        given().when().get(BASE).then().statusCode(401);
        given().when().post(BASE + "/no-such-job/stop").then().statusCode(401);
    }
}
