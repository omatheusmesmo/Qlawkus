package dev.omatheusmesmo.qlawkus.it.consolevoice;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.not;

import java.net.URI;

import org.junit.jupiter.api.Test;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

/**
 * The voice page sits behind the console's credentials, and the console's navigation shows the Voice entry
 * because this distribution ships the extension.
 */
@QuarkusTest
class VoicePageTest {

    @TestHTTPResource("/")
    URI base;

    @Test
    void theVoicePageRequiresCredentials() {
        given().redirects().follow(false).when().get("/console/voice").then().statusCode(302)
                .header("Location", endsWith("/console/login"));
    }

    @Test
    void theVoicePageRendersTheMicrophoneControlsForTheOwner() {
        String session = VoiceClient.session(base, VoiceTestSupport.USER, VoiceTestSupport.PASSWORD);
        given().header("Cookie", session)
                .when().get("/console/voice")
                .then().statusCode(200)
                .body(containsString("id=\"voice-toggle\""))
                .body(containsString("data-socket=\"/console/voice/ws\""))
                .body(containsString("/console/voice.js"));
    }

    @Test
    void theConsoleNavigationLinksTheVoicePage() {
        String session = VoiceClient.session(base, VoiceTestSupport.USER, VoiceTestSupport.PASSWORD);
        given().header("Cookie", session)
                .when().get("/console")
                .then().statusCode(200)
                .body(containsString("href=\"/console/voice\""))
                .body(not(containsString("href=\"/console/voice\" hidden")));
    }
}
