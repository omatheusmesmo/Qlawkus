package dev.omatheusmesmo.qlawkus.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;

@QuarkusTest
class SessionsResourceTest {

    @Inject
    SessionStore sessionStore;

    @Test
    void unauthenticatedReturns401() {
        given().when().get("/api/sessions").then().statusCode(401);
    }

    @Test
    void listCreateCloseAndContext() {
        given().auth().basic("qlawkus", "qlawkus-test")
                .when().get("/api/sessions")
                .then().statusCode(200);

        String created = given().auth().basic("qlawkus", "qlawkus-test").contentType(ContentType.JSON)
                .body("{\"title\": \"API task\"}")
                .when().post("/api/sessions")
                .then().statusCode(201)
                .body("title", equalTo("API task"))
                .body("kind", equalTo("TASK"))
                .extract().path("id");

        given().auth().basic("qlawkus", "qlawkus-test")
                .when().get("/api/sessions")
                .then().statusCode(200)
                .body("id", hasItem(created));

        given().auth().basic("qlawkus", "qlawkus-test")
                .when().get("/api/sessions/" + created)
                .then().statusCode(200)
                .body("title", equalTo("API task"));

        given().auth().basic("qlawkus", "qlawkus-test")
                .when().get("/api/sessions/" + created + "/context")
                .then().statusCode(200)
                .body("title", equalTo("API task"))
                .body("contextPercent", greaterThanOrEqualTo(0));

        given().auth().basic("qlawkus", "qlawkus-test")
                .when().post("/api/sessions/" + created + "/close")
                .then().statusCode(204);

        given().auth().basic("qlawkus", "qlawkus-test")
                .when().get("/api/sessions/" + created)
                .then().statusCode(404);
    }

    @Test
    void mainSessionCannotBeClosed() {
        String mainId = ConversationId.SHARED;
        Instant now = Instant.now();
        sessionStore.save(new Session(mainId, SessionKind.MAIN, SessionStatus.ACTIVE, Lifetime.PERSISTENT, null,
                "Main", null, null, now, now, now, null, null, List.of()));

        given().auth().basic("qlawkus", "qlawkus-test")
                .when().post("/api/sessions/" + mainId + "/close")
                .then().statusCode(409)
                .body("error", containsString("main"));
    }

    @Test
    void invalidStatusFilterReturns400() {
        given().auth().basic("qlawkus", "qlawkus-test")
                .when().get("/api/sessions?status=missing")
                .then().statusCode(400)
                .body("error", containsString("status"));
    }

    @Test
    void invalidLifetimeReturns400() {
        given().auth().basic("qlawkus", "qlawkus-test").contentType(ContentType.JSON)
                .body("{\"title\": \"Bad\", \"lifetime\": \"forever\"}")
                .when().post("/api/sessions")
                .then().statusCode(400);
    }

    @Test
    void internalSessionsCannotBeReadOrClosed() {
        Instant now = Instant.now();
        String crewId = "qlawkus-crew-" + UUID.randomUUID();
        String systemId = "system-" + UUID.randomUUID();
        sessionStore.save(new Session(crewId, SessionKind.CREW, SessionStatus.ACTIVE, Lifetime.EPHEMERAL, null,
                "Crew", null, null, now, now, now, null, null, List.of()));
        sessionStore.save(new Session(systemId, SessionKind.SYSTEM, SessionStatus.ACTIVE, Lifetime.EPHEMERAL, null,
                "System", null, null, now, now, now, null, null, List.of()));

        for (String id : List.of(crewId, systemId)) {
            given().auth().basic("qlawkus", "qlawkus-test")
                    .when().get("/api/sessions/" + id)
                    .then().statusCode(404);
            given().auth().basic("qlawkus", "qlawkus-test")
                    .when().post("/api/sessions/" + id + "/close")
                    .then().statusCode(404);
            assertEquals(SessionStatus.ACTIVE, sessionStore.findRecorded(id).orElseThrow().status());
        }
    }
}
