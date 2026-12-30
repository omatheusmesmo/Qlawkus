package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;

import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.specification.RequestSpecification;

@QuarkusTest
class AdminResourceTest {

    private static final String FACT = "Prefers café in the morning";

    @Inject
    FactStore facts;

    @Test
    void list_withoutAuth_returns401() {
        given()
                .when()
                .get("/api/admin/memory")
                .then()
                .statusCode(401);
    }

    @Test
    void list_returnsMemorySummary() {
        given()
                .auth().basic("qlawkus", "qlawkus-test")
                .when()
                .get("/api/admin/memory")
                .then()
                .statusCode(200)
                .body("journalCount", greaterThanOrEqualTo(0))
                .body("chatMessageCount", greaterThanOrEqualTo(0));
    }

    @Test
    void listJournals_returns200() {
        given()
                .auth().basic("qlawkus", "qlawkus-test")
                .when()
                .get("/api/admin/memory/journals")
                .then()
                .statusCode(200);
    }

    @Test
    void factsNeedAuthentication() {
        given().get("/api/admin/memory/facts").then().statusCode(401);
        given().get("/api/admin/memory/facts/" + FactChunker.factId(FACT)).then().statusCode(401);
        given().delete("/api/admin/memory/facts/" + FactChunker.factId(FACT)).then().statusCode(401);
    }

    @Test
    void aFactIsFoundReadAndDeleted() {
        String id = FactChunker.factId(FACT);
        facts.store(FACT, Map.of("source", "remember-tool", FactStore.STORED_AT, "2026-03-02T09:00:00Z"));

        owner().queryParam("text", "CAFE").queryParam("size", 1).get("/api/admin/memory/facts").then().statusCode(200)
                .body("facts.id", equalTo(List.of(id))).body("facts[0].savedAt", equalTo("2026-03-02T09:00:00Z"))
                .body("total", equalTo(1)).body("page", equalTo(0)).body("size", equalTo(1));
        owner().get("/api/admin/memory/facts/" + id).then().statusCode(200).body("text", equalTo(FACT));

        owner().delete("/api/admin/memory/facts/" + id).then().statusCode(204);
        owner().get("/api/admin/memory/facts/" + id).then().statusCode(404);
        owner().delete("/api/admin/memory/facts/" + id).then().statusCode(404).body("error", equalTo("No fact with that id"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "unknown", "..%2F..%2Fsoul", "0000" })
    void anIdThatIsNotOneIsNotFound(String id) {
        owner().urlEncodingEnabled(false).get("/api/admin/memory/facts/" + id).then().statusCode(404);
        owner().urlEncodingEnabled(false).delete("/api/admin/memory/facts/" + id).then().statusCode(404);
    }

    @ParameterizedTest
    @ValueSource(strings = { "page=-1", "size=0", "size=201" })
    void aPageThatCannotExistIsRefused(String query) {
        owner().get("/api/admin/memory/facts?" + query).then().statusCode(400);
    }

    private static RequestSpecification owner() {
        return given().auth().basic("qlawkus", "qlawkus-test");
    }

    @Test
    void purge_withoutAuth_returns401() {
        given()
                .when()
                .delete("/api/admin/memory")
                .then()
                .statusCode(401);
    }

    @Test
    void purge_withoutParams_returns400() {
        given()
                .auth().basic("qlawkus", "qlawkus-test")
                .when()
                .delete("/api/admin/memory")
                .then()
                .statusCode(400)
                .body("error", equalTo("Specify source, includeJournals=true, or all=true"));
    }

    @Test
    void purge_bySource_returns200() {
        given()
                .auth().basic("qlawkus", "qlawkus-test")
                .queryParam("source", "semantic-extractor")
                .when()
                .delete("/api/admin/memory")
                .then()
                .statusCode(200);
    }

    @Test
    void purge_journals_returns200() {
        given()
                .auth().basic("qlawkus", "qlawkus-test")
                .queryParam("includeJournals", "true")
                .when()
                .delete("/api/admin/memory")
                .then()
                .statusCode(200);
    }

    @Test
    void consolidate_withoutAuth_returns401() {
        given()
                .when()
                .post("/api/admin/memory/consolidate")
                .then()
                .statusCode(401);
    }

    @Test
    void consolidate_returns202() {
        given()
                .auth().basic("qlawkus", "qlawkus-test")
                .when()
                .post("/api/admin/memory/consolidate")
                .then()
                .statusCode(202);
    }

    @Test
    void purge_all_returns204() {
        given()
                .auth().basic("qlawkus", "qlawkus-test")
                .queryParam("all", "true")
                .when()
                .delete("/api/admin/memory")
                .then()
                .statusCode(204);
    }
}
