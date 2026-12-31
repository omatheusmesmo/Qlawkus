package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.not;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.github.tomakehurst.wiremock.client.WireMock;

import dev.omatheusmesmo.qlawkus.cognition.review.FactContradictions;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.testing.QlawkusWireMockStubs;
import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;

@QuarkusTest
@ConnectWireMock
class AdminResourceTest {

    private static final String FACT = "Prefers café in the morning";

    WireMock wiremock;

    @Inject
    FactStore facts;

    @Inject
    FactContradictions contradictions;

    @BeforeEach
    void theModelAnswers() {
        wiremock.resetMappings();
        QlawkusWireMockStubs.registerOpenAiStubs(wiremock);
    }

    @AfterEach
    void theModelIsForgiven() {
        CircuitBreakerMaintenance.get().resetAll();
    }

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

    @Test
    void aFactIsCorrectedAndGetsAnotherId() {
        String corrected = FactChunker.factId("Prefers tea");
        facts.store(FACT, Map.of("source", "remember-tool"));

        put(FACT, Map.of("content", "Prefers tea")).then().statusCode(200).body("id", equalTo(corrected))
                .body("text", equalTo("Prefers tea")).body("origin", equalTo("owner"));
        owner().get("/api/admin/memory/facts/" + FactChunker.factId(FACT)).then().statusCode(404);
        owner().formParam("content", "Prefers tea with milk").put("/api/admin/memory/facts/" + corrected).then()
                .statusCode(200).body("text", equalTo("Prefers tea with milk"));

        owner().delete("/api/admin/memory/facts/" + FactChunker.factId("Prefers tea with milk")).then().statusCode(204);
    }

    @Test
    void aCorrectionThatCannotBeMadeSaysWhy() {
        String day = "The owner planned a trip on that day";
        facts.store(FACT, Map.of("source", "remember-tool"));
        facts.store("Prefers tea", Map.of("source", "remember-tool"));
        facts.store(day, Map.of("source", "episodic-consolidator"));

        given().contentType(ContentType.JSON).body(Map.of("content", "x"))
                .put("/api/admin/memory/facts/" + FactChunker.factId(FACT)).then().statusCode(401);
        put("Never said", Map.of("content", "Prefers tea")).then().statusCode(404);
        put(FACT, Map.of("content", " \n ")).then().statusCode(400).body("field", equalTo("content"));
        put(FACT, Map.of()).then().statusCode(400).body("field", equalTo("content"));
        put(FACT, Map.of("content", "x".repeat(FactStore.MAX_FACT_CHARS + 1))).then().statusCode(400)
                .body("field", equalTo("content"));
        put(FACT, Map.of("content", "Prefers tea")).then().statusCode(409)
                .body("id", equalTo(FactChunker.factId("Prefers tea")));
        put(day, Map.of("content", "The owner stayed home")).then().statusCode(409);

        for (String text : List.of(FACT, "Prefers tea", day)) {
            owner().delete("/api/admin/memory/facts/" + FactChunker.factId(text)).then().statusCode(204);
        }
    }

    @Test
    void aCorrectionThatCannotBeEmbeddedLeavesTheFactAlone() {
        facts.store(FACT, Map.of("source", "remember-tool"));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).atPriority(1)
                .willReturn(WireMock.badRequest()));

        put(FACT, Map.of("content", "Prefers tea")).then().statusCode(503).body("error", not(containsString("tea")));

        owner().get("/api/admin/memory/facts/" + FactChunker.factId(FACT)).then().statusCode(200);
        owner().delete("/api/admin/memory/facts/" + FactChunker.factId(FACT)).then().statusCode(204);
    }

    @Test
    void theOwnerDecidesWhichOfTwoContradictingFactsIsKept() {
        String tea = contradiction(FACT, "Prefers tea in the morning");
        String path = "/api/admin/memory/contradictions";
        given().get(path).then().statusCode(401);
        given().post(path + "/" + FactChunker.factId(FACT) + "/" + tea + "/keep").then().statusCode(401);

        owner().get(path).then().statusCode(200).body("one.text", equalTo(List.of(FACT)))
                .body("other.id", equalTo(List.of(tea)));
        owner().post(path + "/" + FactChunker.factId(FACT) + "/" + tea + "/keep").then().statusCode(204);

        owner().get("/api/admin/memory/facts/" + tea).then().statusCode(404);
        owner().post(path + "/" + tea + "/" + FactChunker.factId(FACT) + "/keep").then().statusCode(404);
        owner().delete("/api/admin/memory/facts/" + FactChunker.factId(FACT)).then().statusCode(204);
    }

    @Test
    void bothFactsStayWhenTheOwnerSaysThatBothAreRight() {
        String water = contradiction(FACT, "Prefers water in the morning " + UUID.randomUUID());
        String path = "/api/admin/memory/contradictions";

        owner().post(path + "/" + water + "/" + FactChunker.factId(FACT) + "/keep-both").then().statusCode(204);

        owner().get(path).then().statusCode(200).body("size()", equalTo(0));
        owner().post(path + "/" + water + "/" + FactChunker.factId(FACT) + "/keep-both").then().statusCode(404);
        owner().delete("/api/admin/memory/facts/" + water).then().statusCode(204);
        owner().delete("/api/admin/memory/facts/" + FactChunker.factId(FACT)).then().statusCode(204);
    }

    private String contradiction(String said, String observed) {
        facts.store(said, Map.of("source", "remember-tool", "origin", "owner"));
        facts.store(observed, Map.of("source", "semantic-extractor", "origin", "observed"));
        String id = FactChunker.factId(observed);
        contradictions.add(FactChunker.factId(said), id);
        return id;
    }

    private static Response put(String fact, Map<String, String> body) {
        return owner().contentType(ContentType.JSON).body(body).put("/api/admin/memory/facts/" + FactChunker.factId(fact));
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
