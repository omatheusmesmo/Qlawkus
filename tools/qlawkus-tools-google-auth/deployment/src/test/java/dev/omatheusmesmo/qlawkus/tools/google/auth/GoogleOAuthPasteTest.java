package dev.omatheusmesmo.qlawkus.tools.google.auth;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

import io.quarkiverse.wiremock.devservice.ConnectWireMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.specification.RequestSpecification;

/**
 * The console's way in: the owner pastes the address the browser ended on and this endpoint completes the
 * authorization. It answers the way console actions do: 204 on success, a JSON {@code error} and the
 * {@code field} on a refusal.
 */
@QuarkusTest
@ConnectWireMock
class GoogleOAuthPasteTest {

    private static final String CALLBACK = "http://localhost:8742/api/google/oauth/callback";
    private static final String PLANTED_CODE = "4/0AQSTgQE-planted-authorization-code";

    WireMock wiremock;

    @Inject
    GoogleAuthorizationUrls urls;

    @BeforeEach
    void stubTheTokenEndpoint() {
        wiremock.resetToDefaultMappings();
        wiremock.resetRequests();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/token")).willReturn(WireMock.okJson(
                "{\"access_token\":\"at\",\"refresh_token\":\"rt\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));
    }

    private String state() {
        return new ConsentQuery(urls.issue(null, null, null)).get("state");
    }

    private RequestSpecification owner() {
        return given().auth().preemptive().basic("qlawkus", "qlawkus-test");
    }

    @Test
    void pasteRequiresAuthentication() {
        given().formParam("url", CALLBACK + "?code=c&state=s")
                .when().post("/api/google/oauth/paste")
                .then().statusCode(401);
    }

    @Test
    void aValidAddressAuthorizesAndAnswersNoContent() {
        owner().formParam("url", CALLBACK + "?state=" + state() + "&code=" + PLANTED_CODE)
                .when().post("/api/google/oauth/paste")
                .then().statusCode(204);
    }

    @Test
    void anAddressOnAnotherPathIsRefusedWithAMessageForTheField() {
        owner().formParam("url", "http://localhost:8742/other?state=" + state() + "&code=" + PLANTED_CODE)
                .when().post("/api/google/oauth/paste")
                .then().statusCode(400)
                .body("field", equalTo("url"))
                .body("error", containsString("/api/google/oauth/callback"))
                .body(not(containsString(PLANTED_CODE)));
    }

    @Test
    void anUnknownStateIsRefusedAndTheErrorNeverEchoesTheCode() {
        owner().formParam("url", CALLBACK + "?state=never-issued&code=" + PLANTED_CODE)
                .when().post("/api/google/oauth/paste")
                .then().statusCode(400)
                .body("field", equalTo("url"))
                .body("error", containsString("start the authorization again"))
                .body(not(containsString(PLANTED_CODE)));
    }

    @Test
    void aBlankFieldIsRefused() {
        owner().formParam("url", "  ")
                .when().post("/api/google/oauth/paste")
                .then().statusCode(400)
                .body("field", equalTo("url"));
    }
}
