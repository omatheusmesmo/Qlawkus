package dev.omatheusmesmo.qlawkus.it.console;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

/**
 * The capability-omission proof: this distribution carries the console without the voice extension, so the
 * voice URL is not served, the chat page offers no voice layer and the navigation has no Voice entry.
 */
@QuarkusTest
class ConsoleVoiceAbsentTest {

    private static final String USER = "qlawkus";
    private static final String PASS = "qlawkus-test";

    @Test
    void theVoicePageIsNotServedWithoutTheExtension() {
        ConsoleAuth.session()
                .when().get("/console/voice")
                .then().statusCode(404);
    }

    @Test
    void theNavigationHasNoVoiceEntryWithoutTheExtension() {
        ConsoleAuth.session()
                .when().get("/console")
                .then().statusCode(200)
                .body(not(containsString("href=\"/console/voice\"")))
                .body(containsString("href=\"/console/chat\""));
    }

    @Test
    void theChatPageOffersNoVoiceLayerWithoutTheExtension() {
        ConsoleAuth.session()
                .when().get("/console/chat")
                .then().statusCode(200)
                .body(not(containsString("id=\"chat-voice\"")))
                .body(not(containsString("voice-layer")))
                .body(not(containsString("/console/voice.js")));
    }

    @Test
    void theVoiceLayerFragmentIsNotServedWithoutTheExtension() {
        ConsoleAuth.session()
                .when().get("/console/voice/layer")
                .then().statusCode(404);
    }
}
