package dev.omatheusmesmo.qlawkus.it.messaging;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.quarkus.test.junit.QuarkusIntegrationTest;

/**
 * The packaged application must read and write a Discord payload exactly as this JVM does. In the native image a
 * type or method that is not registered for reflection makes a property disappear or the read fail, and nothing
 * else in the build decodes a payload there.
 */
@QuarkusIntegrationTest
class DiscordPayloadIT {

    private final ObjectMapper json = new ObjectMapper();
    private final DiscordPayloadFixture jvm = new DiscordPayloadFixture();

    @ParameterizedTest
    @ValueSource(strings = {
            "ready", "guild-create", "message-plain", "message-attachment", "message-bot", "message-reply",
            "interaction-ask", "interaction-verbose", "interaction-status", "interaction-help" })
    void aGatewayEventIsReadAndWrittenAsOnTheJvm(String name) throws IOException {
        String payload = fixture(name);
        assertSame(jvm.event(payload), post("/test/discord/event", payload));
    }

    @Test
    void theGatewayAddressIsReadAndWrittenAsOnTheJvm() throws IOException {
        String payload = fixture("gateway-bot");
        assertSame(jvm.gateway(payload), post("/test/discord/gateway", payload));
    }

    @Test
    void aMessageToSendIsWrittenAsOnTheJvm() throws IOException {
        String message = given().get("/test/discord/message").then().statusCode(200).extract().asString();
        assertSame(jvm.message(), message);
        assertEquals("Fixture title", json.readTree(message).at("/embeds/0/title").asText());
    }

    private void assertSame(String expected, String actual) throws IOException {
        assertTrue(json.readTree(expected).size() > 1, expected);
        assertEquals(json.readTree(expected), json.readTree(actual));
    }

    private static String post(String path, String payload) {
        return given().contentType("text/plain; charset=UTF-8").body(payload)
                .post(path)
                .then().statusCode(200).extract().asString();
    }

    private static String fixture(String name) throws IOException {
        try (var input = DiscordPayloadIT.class.getResourceAsStream("/discord/" + name + ".json")) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
