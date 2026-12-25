package dev.omatheusmesmo.qlawkus.it.websearch;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

import org.junit.jupiter.api.Test;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Runs as {@code @QuarkusTest} here and against the packaged JVM jar or native binary through
 * {@link WebSearchIT}. The native image once failed every search because the naming strategy of the
 * SearXNG DTOs was not registered for reflection, which only this packaged run can catch.
 */
@QuarkusTest
@QuarkusTestResource(SearchStubResource.class)
class WebSearchTest {

    @Test
    void aSearxngResponseIsParsedIntoFramedResults() {
        given().auth().preemptive().basic("qlawkus", "qlawkus-test")
                .queryParam("q", "quarkus")
                .when().get("/api/test/web-search")
                .then().statusCode(200)
                .body(containsString("Title: Quarkus"))
                .body(containsString("Source: https://quarkus.io/"))
                .body(containsString("Supersonic Subatomic Java"))
                .body(containsString("LangChain4j"))
                .body(not(containsString("unavailable")));
    }
}
