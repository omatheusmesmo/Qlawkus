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
 * Voice is a layer on the chat page, not a page of its own: the old URL redirects into the chat, the layer's
 * body is a fragment the chat loads when it opens, and the console's navigation has no Voice entry.
 */
@QuarkusTest
class VoicePageTest {

    private static final String MAIN_SESSION = "qlawkus-shared";

    @TestHTTPResource("/")
    URI base;

    private String session() {
        return VoiceClient.session(base, VoiceTestSupport.USER, VoiceTestSupport.PASSWORD);
    }

    @Test
    void theVoiceUrlRequiresCredentials() {
        given().redirects().follow(false).when().get("/console/voice").then().statusCode(302)
                .header("Location", endsWith("/console/login"));
    }

    @Test
    void theVoiceUrlRedirectsIntoTheChatLayer() {
        given().header("Cookie", session()).redirects().follow(false)
                .when().get("/console/voice")
                .then().statusCode(302)
                .header("Location", endsWith("/console/chat?mode=voice"));
    }

    @Test
    void theRedirectKeepsTheSession() {
        given().header("Cookie", session()).redirects().follow(false)
                .when().get("/console/voice?sessionId=example-session")
                .then().statusCode(302)
                .header("Location", endsWith("/console/chat?sessionId=example-session&mode=voice"));
    }

    @Test
    void theRedirectEncodesTheSession() {
        given().header("Cookie", session()).redirects().follow(false).urlEncodingEnabled(false)
                .when().get("/console/voice?sessionId=a%26mode%3Dx")
                .then().statusCode(302)
                .header("Location", endsWith("/console/chat?sessionId=a%26mode%3Dx&mode=voice"));
    }

    @Test
    void theLayerFragmentRequiresCredentials() {
        given().redirects().follow(false).when().get("/console/voice/layer").then().statusCode(302)
                .header("Location", endsWith("/console/login"));
    }

    @Test
    void theLayerFragmentHoldsTheMicrophoneControlsAndNoPageShell() {
        given().header("Cookie", session())
                .when().get("/console/voice/layer")
                .then().statusCode(200)
                .body(containsString("id=\"voice-toggle\""))
                .body(containsString("data-socket=\"/console/voice/ws\""))
                .body(containsString("class=\"btn btn-primary chat-send\" id=\"voice-send\""))
                .body(containsString("data-worklet=\"/console/voice-capture.js\""))
                .body(not(containsString("<html")))
                .body(not(containsString("<h1>Voice</h1>")));
    }

    @Test
    void theLayerFragmentIsBoundToTheRequestedSession() {
        given().header("Cookie", session())
                .when().get("/console/voice/layer?sessionId=" + MAIN_SESSION)
                .then().statusCode(200)
                .body(containsString("data-session-id=\"" + MAIN_SESSION + "\""));
    }

    @Test
    void anUnknownSessionIsNotFound() {
        given().header("Cookie", session())
                .when().get("/console/voice/layer?sessionId=no-such-session")
                .then().statusCode(404);
    }

    @Test
    void theChatPageOffersTheVoiceLayerBecauseTheExtensionIsPresent() {
        given().header("Cookie", session())
                .when().get("/console/chat")
                .then().statusCode(200)
                .body(containsString("id=\"chat-voice\""))
                .body(containsString("<dialog class=\"voice-layer\" id=\"voice-layer\""))
                .body(containsString("data-layer=\"/console/voice/layer\""))
                .body(containsString("/console/voice.js"))
                .body(containsString("/console/chat-voice.js"));
    }

    @Test
    void theConsoleNavigationHasNoVoiceEntry() {
        given().header("Cookie", session())
                .when().get("/console")
                .then().statusCode(200)
                .body(not(containsString("href=\"/console/voice\"")))
                .body(containsString("href=\"/console/chat\""));
    }
}
